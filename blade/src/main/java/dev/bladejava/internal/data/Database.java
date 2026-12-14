package dev.bladejava.internal.data;

import dev.bladejava.internal.model.Problems;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.User;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.Telemetry;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.pool.HikariPool;
import java.net.URI;
import org.postgresql.util.PSQLException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/** Postgres: its connections, and the transactions on them. */
public final class Database implements AutoCloseable {
    public static final int CONNECTIONS = 16;
    public static final int MAX_CONNECTIONS = 1000;
    public static final int STATEMENT_SECONDS = 30;
    /** A transaction that waits this long for its program holds locks that others need, so the database ends it. */
    private static final int IDLE_IN_TRANSACTION_SECONDS = 60;
    private static final int MAX_WAIT_SECONDS = 30;
    private static final int MAX_TRIES = 5;
    private static final List<String> READ = List.of("set transaction read only");
    private static final List<String> WRITE = List.of("set transaction isolation level serializable");
    private static final List<String> SAVE = List.of(WRITE.getFirst(), "savepoint work");
    private static final Set<String> COLLIDED = Set.of("40001", "40P01");
    /** Of two that look first and then insert the same, one gets these. Looking again tells it why. */
    private static final Set<String> TAKEN = Set.of("23505", "23P01");
    /** The tables changed under a prepared statement. A new connection has none. */
    private static final String STALE_STATEMENT = "0A000";
    private static final String CHECKED = "23514";
    private static final Logger POOL_LOG = Logger.getLogger("com.zaxxer.hikari"); // the JDK forgets settings of loggers nobody holds

    /** The transaction that work on this thread belongs to. */
    public static final ScopedValue<Transaction> CURRENT = ScopedValue.newInstance();

    /** For a step that may take long: it can read, but each statement borrows a connection only while it runs. */
    public static final ScopedValue<Database> READABLE = ScopedValue.newInstance();

    /** Used by one thread. */
    public static final class Transaction {
        public final Database database;
        public final Connection connection;
        public final Optional<User> caller;
        public final boolean readOnly;
        /** Sent together with the first statement, which saves waiting for the database once. */
        public List<String> begin;
        public boolean wakeAfterCommit; // it left something for the loop to do
        public final List<String> saidKeys = new ArrayList<>(); // keys passed to Job.say in this transaction
        public final List<Runnable> afterCommit = new ArrayList<>(); // best-effort cleanup actions after commit
        public SQLException failure; // the first one, which undoes everything even when the program catches it
        public int tries = 1;

        public Transaction(Database database, Connection connection, List<String> begin) {
            this(database, connection, begin, Optional.empty(), false);
        }

        public Transaction(Database database, Connection connection, List<String> begin, Optional<User> caller) {
            this(database, connection, begin, caller, begin.equals(READ));
        }

        public Transaction(Database database, Connection connection, List<String> begin, Optional<User> caller, boolean readOnly) {
            this.database = database;
            this.connection = connection;
            this.begin = begin;
            this.caller = caller;
            this.readOnly = readOnly;
        }
    }

    /** Nothing was done, because others were in the way. */
    public static final class Busy extends RuntimeException {
        public Busy(Throwable cause) {
            super("Nothing was done, because too many others are doing the same. Try again later.", cause);
        }
    }

    /** It was undone and can be run again. */
    private static final class Collision extends Exception {
        public Collision(SQLException cause) {
            super(cause);
        }
    }

    private final String url;
    private final HikariDataSource pool;
    private volatile Map<String, Query.Template> checked = Map.of();
    private volatile Runnable wake = () -> {};
    private final java.util.Map<Class<?>, Object> services = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile Telemetry telemetry;
    private volatile long slowSqlMs = 500L;
    private volatile boolean online;
    /** Only for speed: after a collision, calls of the same method take turns on this server. */
    private final Map<String, ReadWriteLock> turns = new ConcurrentHashMap<>();

    public Database(String url) {
        this(url, CONNECTIONS, STATEMENT_SECONDS);
    }

    /** Statements of the pool end after statementSeconds, 0 for never. The server's own connections and changes to the tables have no limit. */
    public Database(String url, int connections, int statementSeconds) {
        this.url = jdbc(url);
        POOL_LOG.setLevel(Level.WARNING);
        var config = new HikariConfig();
        config.setJdbcUrl(this.url);
        config.setPoolName("blade");
        config.setMaximumPoolSize(connections);
        config.setConnectionInitSql("set statement_timeout = '" + statementSeconds + "s'; set idle_in_transaction_session_timeout = '"
                + IDLE_IN_TRANSACTION_SECONDS + "s'");
        config.setMinimumIdle(1);
        config.setConnectionTimeout(TimeUnit.SECONDS.toMillis(MAX_WAIT_SECONDS));
        try {
            pool = new HikariDataSource(config);
        } catch (HikariPool.PoolInitializationException e) {
            throw new IllegalStateException("Cannot reach the database at " + place(this.url) + ": " + e.getCause().getMessage(), e);
        }
    }

    /** Platforms write postgres://user:password@host:port/name?sslmode=require, which the driver does not take. */
    public static String jdbc(String url) {
        if (url.startsWith("jdbc:postgresql:")) return with(url);
        try {
            var uri = URI.create(url);
            if (!Set.of("postgres", "postgresql").contains(String.valueOf(uri.getScheme())) || uri.getHost() == null) throw new IllegalArgumentException();
            var parameters = new ArrayList<String>();
            if (uri.getRawUserInfo() != null) {
                var user = uri.getRawUserInfo().split(":", 2);
                parameters.add("user=" + user[0]); // the driver decodes it too
                if (user.length == 2) parameters.add("password=" + user[1]);
            }
            if (uri.getRawQuery() != null) parameters.add(uri.getRawQuery().replace("channel_binding=", "channelBinding="));
            return with("jdbc:postgresql://" + uri.getHost() + (uri.getPort() < 0 ? "" : ":" + uri.getPort()) + uri.getRawPath()
                    + "?" + String.join("&", parameters));
        } catch (IllegalArgumentException e) { // its message would show the password
            throw new IllegalStateException("DATABASE_URL must look like postgres://user:password@host:5432/name");
        }
    }

    /** Values go without a type, so that they get the same ones as when the SQL was checked at startup. */
    private static String with(String url) {
        return url + (url.contains("?") ? "&" : "?") + "stringtype=unspecified&ApplicationName=blade&tcpKeepAlive=true";
    }

    private static String place(String url) {
        return url.substring("jdbc:".length()).replaceFirst("\\?.*", "");
    }

    /** A connection of its own, for the server's report, which must not wait behind the program. Gives up after 15 seconds. */
    public Connection connect() throws SQLException {
        var properties = new Properties();
        properties.setProperty("socketTimeout", "15");
        properties.setProperty("connectTimeout", "10");
        return DriverManager.getConnection(url, properties);
    }

    /** From now on the program can run these statements and no others. */
    public void allow(List<Query> queries) {
        checked = queries.stream().map(Query::sql).distinct()
                .collect(Collectors.toUnmodifiableMap(sql -> sql, Query.Template::parse));
    }

    public void setWake(Runnable wake) {
        this.wake = wake;
    }

    public <T> void attach(Class<T> type, T instance) {
        services.put(type, instance);
    }

    @SuppressWarnings("unchecked")
    public <T> T service(Class<T> type) {
        return (T) services.get(type);
    }

    public void setObservability(Telemetry telemetry, Duration slowSqlThreshold, boolean online) {
        this.telemetry = telemetry;
        this.slowSqlMs = slowSqlThreshold == null ? 500L : Math.max(0L, slowSqlThreshold.toMillis());
        this.online = online;
    }

    public Telemetry telemetry() {
        return telemetry;
    }

    public long slowSqlMs() {
        return slowSqlMs;
    }

    public boolean online() {
        return online;
    }

    /** Rules reads the SQL from the code. Checks it was seen at startup and expands optional {...} parts. */
    public static Query.Bound bind(String sql, Object[] values) {
        var database = CURRENT.isBound() ? CURRENT.get().database : READABLE.isBound() ? READABLE.get() : null;
        if (database == null) return new Query.Bound(sql, values);
        var template = database.checked.get(sql);
        if (template == null) {
            throw new IllegalStateException("This SQL was not checked at startup. Call Db in a method that an action calls directly: " + sql);
        }
        return template.bind(values);
    }

    // ---- Transactions

    /** Runs one statement that cannot change anything. */
    public <T> T read(Callable<T> work) throws Exception {
        for (int tries = 1; ; tries++) {
            try {
                return attempt(READ, Optional.empty(), tries, work);
            } catch (Collision e) {
                if (tries == MAX_TRIES) throw new Busy(e.getCause());
            }
        }
    }

    /** Runs this work in a transaction, as if no other ran at the same time, and again when that did not work out. */
    public <T> T write(String name, Callable<T> work) throws Exception {
        return write(name, Optional.empty(), work);
    }

    /** Runs this work in a transaction for this caller. */
    public <T> T write(String name, Optional<User> caller, Callable<T> work) throws Exception {
        return write(name, WRITE, caller, work);
    }

    /** Like write, and the work can call undo. */
    public <T> T save(String name, Optional<User> caller, Callable<T> work) throws Exception {
        return write(name, SAVE, caller, work);
    }

    /** Takes back what a save changed so far because of this problem, and keeps its transaction. */
    public static void undo(Problem because) throws SQLException {
        var transaction = CURRENT.get();
        if (transaction.failure != null && canRunAgain(transaction.failure, transaction.tries, because)) throw transaction.failure;
        if (transaction.begin.isEmpty()) execute(transaction.connection, "rollback to savepoint work");
        transaction.failure = null;
        transaction.wakeAfterCommit = false;
        transaction.saidKeys.clear();
        transaction.afterCommit.clear();
    }

    private <T> T write(String name, List<String> begin, Optional<User> caller, Callable<T> work) throws Exception {
        var turn = turns.computeIfAbsent(name, _ -> new ReentrantReadWriteLock(true));
        for (int tries = 1; ; tries++) {
            var lock = tries == 1 ? turn.readLock() : turn.writeLock();
            boolean locked = lock.tryLock(1, TimeUnit.SECONDS); // without it the database still decides
            try {
                return attempt(begin, caller, tries, work);
            } catch (Collision e) {
                if (tries == MAX_TRIES) throw new Busy(e.getCause());
            } finally {
                if (locked) lock.unlock();
            }
            if (tries > 1) Thread.sleep(ThreadLocalRandom.current().nextInt(10 << tries)); // another server is in the way
        }
    }

    private <T> T attempt(List<String> begin, Optional<User> caller, int tries, Callable<T> work) throws Exception {
        try (var connection = connection()) {
            connection.setAutoCommit(false);
            var transaction = new Transaction(this, connection, begin, caller);
            transaction.tries = tries;
            T result;
            try {
                result = ScopedValue.where(CURRENT, transaction).call(work::call);
                if (transaction.failure != null) throw transaction.failure;
                connection.commit();
            } catch (Throwable e) {
                rollback(connection);
                var failure = transaction.failure == null && e instanceof SQLException last ? last : transaction.failure;
                if (failure != null && canRunAgain(failure, tries, e)) {
                    if (STALE_STATEMENT.equals(failure.getSQLState())) pool.evictConnection(connection);
                    throw new Collision(failure);
                }
                throw e;
            }
            if (!transaction.saidKeys.isEmpty()) wakeSaid(transaction.saidKeys);
            if (transaction.wakeAfterCommit || !transaction.saidKeys.isEmpty()) wake.run();
            for (var hook : transaction.afterCommit) {
                try {
                    hook.run();
                } catch (Throwable t) {
                    Logs.LOG.log(System.Logger.Level.WARNING, "Post-commit action failed", t);
                }
            }
            return result;
        }
    }

    /** Wakes any job listening on these keys after commit; Loop.look is the backstop if this server dies before it runs. */
    private void wakeSaid(List<String> keys) {
        try {
            statement(() -> Sql.run(
                    "update blade_job set state = 'WORKING', wake_at = now(), hears = null where state = 'LISTENING' and hears = any(?)", keys));
        } catch (Exception e) {
            Logs.LOG.log(System.Logger.Level.WARNING, "Could not wake listening jobs right away; the loop will", e);
        }
    }

    /** A rule of the database said no: a Problem the caller can read, with the column when there is one. */
    public RuntimeException refusal(SQLException e, String sql) {
        var state = String.valueOf(e.getSQLState());
        if (!(e instanceof PSQLException p) || p.getServerErrorMessage() == null || !(TAKEN.contains(state) || state.equals(CHECKED))) {
            return new IllegalStateException(e.getMessage() + " in: " + sql, e);
        }
        var said = p.getServerErrorMessage();
        Optional<String> column;
        if (state.equals("23505")) {
            var key = Pattern.compile("Key \\(([a-z_][a-z0-9_]*)\\)=").matcher(String.valueOf(said.getDetail()));
            column = key.lookingAt() ? Optional.of(key.group(1)) : Optional.empty();
        } else {
            column = columnOf(said.getSchema(), said.getTable(), said.getConstraint());
        }
        var problem = switch (state) {
            case CHECKED -> Problems.of(400, "invalid", column.map(c -> "This " + c + " is not allowed").orElse("This is not allowed"), column);
            case "23505" -> Problems.of(409, "duplicate", column.map(c -> "This " + c + " is taken").orElse("This is there already"), column);
            default -> Problem.conflict("This is in the way of something there already");
        };
        problem.initCause(e);
        return problem;
    }

    /** The one column a constraint is about, read on another connection because this transaction is broken now. */
    private Optional<String> columnOf(String schema, String table, String constraint) {
        if (schema == null || table == null || constraint == null) return Optional.empty();
        try (var connection = pool.getConnection(); var statement = connection.prepareStatement("""
                select a.attname from pg_constraint c join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any(c.conkey)
                where c.conname = ? and c.conrelid = (quote_ident(?) || '.' || quote_ident(?))::regclass""")) {
            statement.setString(1, constraint);
            statement.setString(2, schema);
            statement.setString(3, table);
            var columns = new ArrayList<String>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) columns.add(rows.getString(1));
            }
            return columns.size() == 1 ? Optional.of(columns.getFirst()) : Optional.empty();
        } catch (SQLException e) {
            return Optional.empty();
        }
    }

    private static boolean canRunAgain(SQLException failure, int tries, Throwable thrown) {
        var state = String.valueOf(failure.getSQLState());
        return COLLIDED.contains(state) || tries == 1 && (!(thrown instanceof Problem) || thrown.getCause() == failure) // the program did not decide
                && (TAKEN.contains(state) || state.equals(STALE_STATEMENT));
    }

    /** Runs one statement of Blade's own, which is a transaction by itself. */
    public <T> T statement(Callable<T> work) throws Exception {
        try (var connection = connection()) {
            return ScopedValue.where(CURRENT, new Transaction(this, connection, List.of())).call(work::call);
        }
    }

    private Connection connection() throws SQLException {
        try {
            return pool.getConnection();
        } catch (SQLTransientConnectionException e) {
            if (e.getCause() != null) throw e; // it is not busy, it is gone
            throw new Busy(e);
        }
    }

    /** Whether the database was away, and nobody knows if it did the work. */
    public static boolean wasAway(Throwable e) {
        return e instanceof Busy || e instanceof SQLTransientConnectionException || cause(e).map(SQLException::getSQLState)
                .filter(state -> state.startsWith("08") || state.startsWith("57P") || state.startsWith("53")).isPresent();
    }

    private static Optional<SQLException> cause(Throwable e) {
        return e == null ? Optional.empty() : e instanceof SQLException found ? Optional.of(found) : cause(e.getCause());
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            // The connection is gone, and the transaction with it.
        }
    }

    public static void execute(Connection connection, String sql) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Override
    public void close() {
        pool.close();
    }
}
