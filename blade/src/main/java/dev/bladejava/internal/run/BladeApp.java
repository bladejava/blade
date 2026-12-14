package dev.bladejava.internal.run;

import dev.bladejava.internal.model.Bridge;

import dev.bladejava.Login;
import dev.bladejava.Model;
import dev.bladejava.OnSignUp;
import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.Slice;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.Who;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.RateLimiter;
import dev.bladejava.internal.data.Rules;
import dev.bladejava.internal.data.Scratch;
import dev.bladejava.internal.data.Sql;
import dev.bladejava.internal.data.Tables;
import dev.bladejava.internal.model.Action;
import dev.bladejava.internal.model.Alerts;
import dev.bladejava.internal.model.Answer;
import dev.bladejava.internal.model.Call;
import dev.bladejava.internal.model.Crypto;
import dev.bladejava.internal.model.JsonCodec;
import dev.bladejava.internal.model.Logs;
import dev.bladejava.internal.model.PagingModel;
import dev.bladejava.internal.model.Problems;
import dev.bladejava.internal.model.Program;
import dev.bladejava.internal.model.Task;
import dev.bladejava.internal.model.Telemetry;
import dev.bladejava.internal.model.Types;
import dev.bladejava.internal.model.Uploads;
import dev.bladejava.internal.spi.Access;
import java.io.Serializable;
import java.lang.System.Logger.Level;
import java.net.URI;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Core running application state (database, settings, files, mail, jobs, actions and execution gate).
 * Kept in {@code internal.run} so {@code internal.web} (Http/Mcp) depends only downward.
 */
public final class BladeApp {
    public static final Duration MAX_CLOSE = Duration.ofSeconds(10);

    @FunctionalInterface
    public interface BuiltinFactory {
        Map<String, Action> attach(BladeApp app, Map<String, Action> programActions);
    }

    /**
     * Where it runs. The alerts go to a URL when there is one. A test replays reads as a stranger. The file named by
     * BLADE_FORCE_DB may destroy data or break the running version.
     */
    public record Config(String database, int port, List<Duration> pauses, Optional<URI> alerts, boolean test,
                         Optional<String> forceDb, boolean online, Optional<String> secret, Map<String, String> env,
                         Path dataDir, int proxies, Optional<String> bladeUrl,
                         Duration slowSql, Optional<URI> otlpEndpoint) {
        public Config(String database, int port, List<Duration> pauses, Optional<URI> alerts, boolean test, Optional<String> forceDb, boolean online) {
            this(database, port, pauses, alerts, test, forceDb, online, Optional.empty(), Map.of(), Path.of("data"), online ? 1 : 0,
                    Optional.empty(), Duration.ofMillis(500), Optional.empty());
        }

        public Config(String database, int port, List<Duration> pauses, Optional<URI> alerts, boolean test,
                      Optional<String> forceDb, boolean online, Optional<String> secret, Map<String, String> env,
                      Path dataDir, int proxies, Optional<String> bladeUrl) {
            this(database, port, pauses, alerts, test, forceDb, online, secret, env, dataDir, proxies, bladeUrl,
                    Duration.ofMillis(500), Optional.empty());
        }
    }

    /** A stranger got the same answer as the user who asked. Only in a test. */
    public static final class Stranger extends RuntimeException {
        public Stranger(String message) {
            super(message);
        }
    }

    public final String name;
    public final String version;
    public final boolean online;
    public final Set<Path> places;
    public final Map<String, Action> actions;
    public final Map<String, Login> logins;
    public final List<OnSignUp> onSignUps;
    public final Set<String> roles;
    public final Jobs jobs;
    public final JobEvents events;
    public final SettingsStore settings;
    public final FilesStore files;
    public final Mailer mailer;
    public final OidcLogin oidc;
    public final Crypto crypto;
    public final int proxies;
    public final Optional<String> ipHeader;
    public final Optional<String> bladeUrl;
    public final Optional<URI> alerts;
    public final Logs.Config logsConfig;
    public final Telemetry telemetry;
    public final Optional<String> mcpSecret;
    private final Optional<String> firstAdminToken;
    private final Database database;
    private final Loop loop;
    private final List<dev.bladejava.internal.data.Query> preparedQueries;
    private final Runnable afterClose;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final boolean test;
    private final Optional<Model> model;
    private final List<String> strangers = new CopyOnWriteArrayList<>();
    private volatile User stranger;

    public BladeApp(Program program, Config config, BuiltinFactory builtins, Runnable afterClose) {
        this.afterClose = afterClose;
        test = config.test;
        online = config.online;
        proxies = config.proxies;
        ipHeader = parseIpHeader(config.env);
        bladeUrl = config.bladeUrl;
        alerts = config.alerts;
        logsConfig = new Logs.Config(config.online, config.slowSql);
        Logs.configure(config.online, config.slowSql);
        Logs.install();
        places = program.places();
        logins = program.logins();
        onSignUps = program.onSignUps();
        model = program.model();
        Locale.setDefault(Locale.ROOT);
        name = program.name();
        int maxRunningForUser = Jobs.parseLimit(config.env(), "BLADE_MAX_JOBS_PER_USER",
                Jobs.DEFAULT_MAX_RUNNING_FOR_USER, 1, Jobs.MAX_RUNNING_FOR_USER_LIMIT);
        int maxOutside = Jobs.parseLimit(config.env(), "BLADE_MAX_JOBS_CONCURRENT",
                Jobs.DEFAULT_MAX_OUTSIDE, 1, Jobs.MAX_OUTSIDE_LIMIT);
        int jobRetentionDays = Jobs.parseLimit(config.env(), "BLADE_JOB_RETENTION_DAYS",
                Loop.DEFAULT_JOB_RETENTION_DAYS, 0, Loop.MAX_JOB_RETENTION_DAYS);
        crypto = Crypto.configure(config.secret, config.online, config.test, config.dataDir);
        mcpSecret = online || test ? Optional.empty() : Optional.of(Crypto.localSecret(config.dataDir, "mcp-secret"));
        var mistakes = new ArrayList<String>();
        var programActions = program.actions(mistakes);
        var rules = new Rules(programActions.values(), program);
        mistakes.addAll(rules.mistakes());
        roles = Set.copyOf(rules.roles());
        version = rules.build();
        telemetry = Telemetry.create(config.otlpEndpoint, name, version);
        database = new Database(config.database,
                Jobs.parseLimit(config.env(), "BLADE_DB_CONNECTIONS", Database.CONNECTIONS, 1, Database.MAX_CONNECTIONS),
                Jobs.parseLimit(config.env(), "BLADE_DB_STATEMENT_SECONDS", Database.STATEMENT_SECONDS, 0, 86_400));
        var allSettingTypes = new LinkedHashSet<Class<?>>(program.settingTypes());
        allSettingTypes.addAll(rules.settingTypes());
        settings = new SettingsStore(database, crypto, config.online, allSettingTypes, program.providedSettings(), config.env, mistakes);
        files = new FilesStore(database, crypto, settings);
        mailer = new Mailer(database, settings, config.online, config.bladeUrl);
        oidc = new OidcLogin(settings, config.online);
        actions = builtins.attach(this, programActions);
        try {
            Tables.prepare(database, name, program.changes(), rules.queries(), config.forceDb, mistakes);
            database.attach(SettingsStore.class, settings);
            database.attach(FilesStore.class, files);
            database.setObservability(telemetry, config.slowSql, config.online);
            settings.reencryptAll();
            settings.logMissing(this::sendAlert);
            firstAdminToken = online ? database.statement(Users::ensureFirstAdminLink) : Optional.empty();
            firstAdminToken.ifPresent(token -> Logs.LOG.log(Level.INFO, "No admin exists yet. Open this one-time link to create the first admin: /blade/setup/{0}", token));
            preparedQueries = rules.queries().stream().map(Rules.Found::query).distinct().toList();
            database.allow(preparedQueries);
            var server = UUID.randomUUID();
            var journal = new Journal(server, rules.build());
            events = new JobEvents();
            jobs = new Jobs(database, journal, events, settings, model, actions, rules.tasks(), config.pauses, telemetry, logsConfig,
                    maxRunningForUser, maxOutside);
            events.setPoller(jobs::pollWatched);
            loop = new Loop(database, journal, jobs, mailer, settings, actions, server, rules.build(), this::alertUrl, logsConfig,
                    jobRetentionDays);
            jobs.setLoop(loop);
            database.setWake(loop::wake);
            settings.setWake(loop::wake);
        } catch (RuntimeException e) {
            if (telemetry != null) telemetry.close();
            database.close();
            throw e;
        } catch (Exception e) {
            if (telemetry != null) telemetry.close();
            database.close();
            throw new IllegalStateException("Cannot use the database: " + e.getMessage(), e);
        }
    }

    public void startLoop() throws Exception {
        loop.start(preparedQueries);
    }

    public void abortStartup() {
        if (telemetry != null) telemetry.close();
        database.close();
    }

    public String signIn(String name) {
        return statement(() -> Users.signIn(name));
    }

    public User userForToken(String token) {
        return statement(() -> Users.find(token))
                .orElseThrow(() -> new IllegalArgumentException("Nobody is signed in with this token. Use what signIn returns."));
    }

    public void answer(boolean yes) {
        statement(() -> Scratch.answer(yes));
        loop.wake();
        awaitRest();
    }

    public void advance(Duration time) {
        statement(() -> Scratch.advance(time));
        loop.wake();
        awaitRest();
    }

    public Optional<String> firstAdminToken() {
        return firstAdminToken;
    }

    public void awaitRest() {
        for (long end = System.nanoTime() + Duration.ofSeconds(30).toNanos(); !statement(Scratch::isAtRest); ) {
            if (System.nanoTime() > end) throw new IllegalStateException("The jobs are still running after 30 seconds");
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    public <T> T statement(Callable<T> work) {
        try {
            return database.statement(work);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public <T> T writeTx(String name, Optional<User> caller, Callable<T> work) throws Exception {
        return database.write(name, caller, work);
    }

    public Optional<Users.Principal> sessionByCookie(String token) throws Exception {
        return database.statement(() -> Users.findSession(token, Users.AuthKind.COOKIE));
    }

    public Optional<Users.Principal> principalByBearer(String token) throws Exception {
        return database.statement(() -> Users.findBearer(token));
    }

    public String guest(String ip) throws Exception {
        return database.statement(() -> {
            RateLimiter.take(Users.GUESTS, "blade/guest", Optional.empty(), ip);
            return Users.guest();
        });
    }

    public Login.Person invokeLogin(Login login, Request request) throws Exception {
        return ScopedValue.where(Database.READABLE, database).call(() -> login.person(request));
    }

    /** Runs all discovered {@link OnSignUp} hooks inside the active sign-up write transaction. */
    public void runOnSignUp(User user) {
        for (var hook : onSignUps) hook.onSignUp(user);
    }

    public UsageStats.DailySummary todayUsage() throws Exception {
        return UsageStats.todaySummary(database);
    }

    public UsageStats.DailySummary dailyUsage() throws Exception {
        return UsageStats.dailySummary(database);
    }

    public static Optional<String> parseIpHeader(Map<String, String> env) {
        var raw = env.get("BLADE_IP_HEADER");
        if (raw == null || raw.isBlank()) return Optional.empty();
        var header = raw.strip();
        if (header.length() > 64 || !header.matches("[A-Za-z0-9-]+")) {
            throw new IllegalStateException("BLADE_IP_HEADER is '" + raw
                    + "'. Use a valid HTTP header name such as CF-Connecting-IP or X-Real-IP.");
        }
        return Optional.of(header);
    }

    public List<Map<String, Object>> listUserTables() throws Exception {
        return database.statement(() -> {
            var names = Sql.list(String.class, """
                    select table_name from information_schema.tables
                    where table_schema in ('public', current_schema())
                      and table_type = 'BASE TABLE'
                      and table_name not like 'blade\\_%' escape '\\'
                      and not (table_schema = 'blade_clock' and table_name = 'ahead')
                    order by table_name""");
            var out = new ArrayList<Map<String, Object>>();
            for (var t : names) {
                long rows = countTableRows(t);
                out.add(JsonCodec.object("name", t, "rows", rows));
            }
            return out;
        });
    }

    private long countTableRows(String validatedTableName) {
        var quoted = '"' + validatedTableName.replace("\"", "\"\"") + '"';
        return Sql.list(Long.class, "select count(*) from " + quoted).getFirst();
    }

    public Map<String, Object> readUserTable(String tableName, int limit, int offset) throws Exception {
        return database.statement(() -> {
            var allowed = Sql.list(String.class, """
                    select table_name from information_schema.tables
                    where table_schema in ('public', current_schema())
                      and table_type = 'BASE TABLE'
                      and table_name not like 'blade\\_%' escape '\\'
                      and not (table_schema = 'blade_clock' and table_name = 'ahead')""");
            if (!allowed.contains(tableName)) throw Problem.notFound("There is no table " + tableName);
            var quoted = '"' + tableName.replace("\"", "\"\"") + '"';
            var conn = Database.CURRENT.get().connection;
            var columns = new ArrayList<String>();
            var rows = new ArrayList<Map<String, Object>>();
            int cappedLimit = Math.clamp(limit, 1, 200);
            int cappedOffset = Math.max(0, offset);
            try (var stmt = conn.prepareStatement("select * from " + quoted + " limit ? offset ?")) {
                stmt.setInt(1, cappedLimit);
                stmt.setInt(2, cappedOffset);
                try (ResultSet rs = stmt.executeQuery()) {
                    var meta = rs.getMetaData();
                    int count = meta.getColumnCount();
                    for (int i = 1; i <= count; i++) columns.add(meta.getColumnLabel(i));
                    while (rs.next()) {
                        var row = new LinkedHashMap<String, Object>();
                        for (int i = 1; i <= count; i++) {
                            Object val = rs.getObject(i);
                            row.put(columns.get(i - 1), val == null ? null : val.toString());
                        }
                        rows.add(row);
                    }
                }
            }
            long total = countTableRows(tableName);
            return JsonCodec.object("table", tableName, "columns", columns, "rows", rows, "total", total);
        });
    }

    public boolean isHealthy() {
        try {
            return database.statement(() -> Sql.list(int.class, "select 1")).size() == 1;
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "The database does not answer", e);
            return false;
        }
    }

    public Optional<URI> alertUrl() {
        if (alerts.isPresent()) return alerts;
        var raw = settings.bladeString("alertUrl", "").strip();
        if (raw.isEmpty()) return Optional.empty();
        try {
            return Optional.of(URI.create(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    public void sendAlert(Map<String, Object> payload) {
        Alerts.sendAsync(alertUrl(), payload);
    }

    public boolean isStopping() {
        return closed.get();
    }

    private record ErrorGroup(String place, String source, String message, long count, Instant firstSeen, Instant lastSeen) {}

    public List<Map<String, Object>> listErrors(int limit) throws Exception {
        return database.statement(() -> Sql.list(ErrorGroup.class, """
                select place, source, message, count, first_seen, last_seen
                from blade_error_place order by last_seen desc, place asc limit ?""", limit))
                .stream()
                .map(e -> JsonCodec.object(
                        "place", e.place,
                        "source", e.source,
                        "message", e.message,
                        "count", e.count,
                        "firstSeen", e.firstSeen.toString(),
                        "lastSeen", e.lastSeen.toString()))
                .toList();
    }

    public void recordError(Optional<User> user, String message, Optional<String> stack, Optional<String> info, Optional<String> url) {
        String place = clientErrorPlace(message, stack, url);
        Logs.LOG.log(Level.WARNING, "Client error at {0}: {1}", place, message);
        recordErrorPlace("client", place, user.map(User::id), message, stack, info, url);
    }

    public void recordServerError(Long userId, String what, Throwable e) {
        String place = serverErrorPlace(e);
        String msg = serverErrorMessage(e);
        String stack = Logs.stackTrace(e, 4000);
        recordErrorPlace("server", place, Optional.ofNullable(userId), msg, Optional.of(stack), Optional.ofNullable(what), Optional.empty());
    }

    private void recordErrorPlace(String source, String place, Optional<Long> userId, String message,
                                  Optional<String> stack, Optional<String> info, Optional<String> url) {
        String safePlace = truncate(place, 300);
        String safeMsg = truncate(message == null || message.isBlank() ? "Unknown error" : message, 1000);
        try {
            boolean isNew = database.statement(() -> {
                Sql.run("insert into blade_error(person, source, place, message, stack, info, url) values(?, ?, ?, ?, ?, ?, ?)",
                        userId, source, safePlace, safeMsg, stack, info, url);
                return Sql.list(Boolean.class, """
                        with ins as (
                            insert into blade_error_place(place, source, message)
                            values(?, ?, ?)
                            on conflict (place) do nothing
                            returning place
                        ),
                        upd as (
                            update blade_error_place
                            set count = count + 1, message = ?, last_seen = now()
                            where place = ? and not exists (select 1 from ins)
                        )
                        select exists (select 1 from ins)""",
                        safePlace, source, safeMsg, safeMsg, safePlace).getFirst();
            });
            if (isNew) {
                sendAlert(JsonCodec.object(
                        "kind", "error",
                        "source", source,
                        "place", safePlace,
                        "message", safeMsg,
                        "text", "New " + source + " error at " + safePlace + ": " + safeMsg));
            }
        } catch (Exception ex) {
            Logs.LOG.log(Level.WARNING, "Could not save error", ex);
        }
    }

    private static String serverErrorPlace(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            for (var el : t.getStackTrace()) {
                if (isAppFrame(el.getClassName())) {
                    return el.getClassName() + "." + el.getMethodName() + (el.getLineNumber() >= 0 ? ":" + el.getLineNumber() : "");
                }
            }
        }
        var trace = e.getStackTrace();
        if (trace.length > 0) {
            var el = trace[0];
            return el.getClassName() + "." + el.getMethodName() + (el.getLineNumber() >= 0 ? ":" + el.getLineNumber() : "");
        }
        return e.getClass().getName();
    }

    private static boolean isAppFrame(String className) {
        if (className.startsWith("dev.bladejava.")) return false;
        return !className.startsWith("java.")
                && !className.startsWith("javax.")
                && !className.startsWith("jdk.")
                && !className.startsWith("sun.")
                && !className.startsWith("com.sun.")
                && !className.startsWith("org.postgresql.")
                && !className.startsWith("com.zaxxer.")
                && !className.startsWith("org.slf4j.");
    }

    private static String serverErrorMessage(Throwable e) {
        String name = e.getClass().getSimpleName();
        String msg = e.getMessage();
        return msg == null || msg.isBlank() ? name : name + ": " + msg;
    }

    private static String clientErrorPlace(String message, Optional<String> stack, Optional<String> url) {
        if (stack.isPresent() && !stack.get().isBlank()) {
            var lines = stack.get().split("\\r?\\n");
            for (var raw : lines) {
                var line = raw.strip();
                if (line.isEmpty()) continue;
                if (line.startsWith("at ") || line.contains("@") || line.matches(".*:\\d+(:\\d+)?\\)?$")) {
                    return line;
                }
            }
            for (var raw : lines) {
                var line = raw.strip();
                if (!line.isEmpty() && !line.equals(message)) return line;
            }
        }
        return url.filter(u -> !u.isBlank()).orElse("client") + ": " + truncate(message == null ? "" : message, 200);
    }

    private static String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() > maxLen ? s.substring(0, maxLen) : s;
    }

    /** Runs this action for a caller who may call it. */
    public Answer call(Action action, Call call, Object... given) throws Exception {
        if (closed.get()) throw new Database.Busy(null);
        var arguments = ScopedValue.where(Uploads.STORE, files).where(Uploads.CALLER, call.user())
                .call(() -> action.fields().arguments(call.arguments()));
        if (action.limit().isPresent()) {
            database.statement(() -> {
                RateLimiter.take(action.limit().get(), action.name(), call.user(), call.ip());
                return null;
            });
        } else if (action.write() && action.who() == Who.EVERYONE && !action.isWebhook()
                && !call.user().map(User::admin).orElse(false)) {
            database.statement(() -> {
                RateLimiter.take(Users.EVERYONE_WRITE_LIMIT, "blade/everyone-write", Optional.empty(), call.ip());
                return null;
            });
        }
        var allList = new ArrayList<Object>();
        call.user().ifPresent(allList::add);
        for (var one : given) if (one != null) allList.add(one);
        if (action.takes(Request.class) && allList.stream().noneMatch(Request.class::isInstance)) {
            allList.add(Bridge.newRequest("", Map.of(), Map.of(), call.ip()));
        }
        var all = allList.toArray();
        if (action.isJob()) return ScopedValue.where(Uploads.STORE, files).where(Uploads.CALLER, call.user())
                .call(() -> jobs.start(action, call, all));
        if (action.write()) return ScopedValue.where(Uploads.STORE, files).where(Uploads.CALLER, call.user())
                .call(() -> action.target() instanceof Action.BeforeWrite before
                        ? before.around(action, arguments, () -> jobs.write(action, call, all))
                        : jobs.write(action, call, all));
        if (action.returnsResponse()) {
            var response = readResponse(action, arguments, all);
            if (test && action.who() == Who.USER && action.role().isEmpty()) askStrangerResponse(action, arguments, response, call.user().orElseThrow(), all);
            return new Answer.Responded(response);
        }
        if (action.returnsDirectFile()) {
            var upload = readUpload(action, arguments, all);
            if (test && action.who() == Who.USER && action.role().isEmpty()) askStrangerUpload(action, arguments, upload, call.user().orElseThrow(), all);
            return new Answer.FileReply(upload);
        }
        var result = read(action, arguments, all);
        if (test && action.who() == Who.USER && action.role().isEmpty()) askStranger(action, arguments, result, call.user().orElseThrow(), all);
        return new Answer.Done(result);
    }

    private String read(Action action, Object[] arguments, Object... given) throws Exception {
        return ScopedValue.where(Database.READABLE, database).where(Uploads.STORE, files).call(() -> action.run(arguments, given));
    }

    private Response readResponse(Action action, Object[] arguments, Object... given) throws Exception {
        return ScopedValue.where(Database.READABLE, database).where(Uploads.STORE, files).call(() -> action.invokeResponse(arguments, given));
    }

    private Upload readUpload(Action action, Object[] arguments, Object... given) throws Exception {
        return ScopedValue.where(Database.READABLE, database).where(Uploads.STORE, files).call(() -> action.invokeUpload(arguments, given));
    }

    private void askStranger(Action action, Object[] arguments, String answer, User user, Object[] given) {
        if (List.of("null", "[]", "{}", "\"\"", "0", "false").contains(answer)) return;
        if (stranger == null) stranger = statement(Users::stranger);
        String seen;
        try {
            seen = read(action, arguments, withUser(given, stranger));
        } catch (Exception e) {
            return;
        }
        if (!seen.equals(answer)) return;
        var text = action.name() + " is a USER read, and a stranger who asked the same got the same answer as " + user.name() + ": " + answer
                + "\n    Use the User in the where, or write @Read(ANY_USER) if everyone who is signed in may see it.";
        strangers.add(text);
        throw new Stranger(text);
    }

    private void askStrangerResponse(Action action, Object[] arguments, Response answer, User user, Object[] given) {
        var access = Access.get();
        if (access.responseBody(answer).length == 0 && access.responseHeaders(answer).isEmpty()) return;
        if (stranger == null) stranger = statement(Users::stranger);
        Response seen;
        try {
            seen = readResponse(action, arguments, withUser(given, stranger));
        } catch (Exception e) {
            return;
        }
        if (access.responseStatus(seen) != access.responseStatus(answer)
                || !access.responseContentType(seen).equals(access.responseContentType(answer))
                || !access.responseHeaders(seen).equals(access.responseHeaders(answer))
                || !Arrays.equals(access.responseBody(seen), access.responseBody(answer))) return;
        var text = action.name() + " is a USER read, and a stranger who asked the same got the same response as " + user.name()
                + "\n    Use the User in the where, or write @Read(ANY_USER) if everyone who is signed in may see it.";
        strangers.add(text);
        throw new Stranger(text);
    }

    private void askStrangerUpload(Action action, Object[] arguments, Upload answer, User user, Object[] given) {
        if (stranger == null) stranger = statement(Users::stranger);
        Upload seen;
        try {
            seen = readUpload(action, arguments, withUser(given, stranger));
        } catch (Exception e) {
            return;
        }
        if (!seen.equals(answer)) return;
        var text = action.name() + " is a USER read, and a stranger who asked the same got the same file as " + user.name()
                + "\n    Use the User in the where, or write @Read(ANY_USER) if everyone who is signed in may see it.";
        strangers.add(text);
        throw new Stranger(text);
    }

    private static Object[] withUser(Object[] given, User replacement) {
        var copy = given.clone();
        for (int i = 0; i < copy.length; i++) {
            if (copy[i] instanceof User) copy[i] = replacement;
        }
        return copy;
    }

    public Object callAction(User user, Serializable reference, Object[] arguments) {
        var method = Task.method(reference);
        var action = actions.values().stream().filter(one -> one.method().equals(method)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(Types.label(method) + " is no action of this program"));
        if (!action.allows(Optional.of(user))) throw new Problem(user.name() + " may not call " + action.name());
        try {
            Answer answer;
            if (action.isWebhook()) {
                if (arguments.length != 1 || !(arguments[0] instanceof Request request)) {
                    throw new IllegalArgumentException(action.name() + " takes a Request. Make one with Request.of(body, header, value, ...).");
                }
                answer = ScopedValue.where(Logs.CONFIG, logsConfig)
                        .where(Logs.CONTEXT, Logs.userContext(Optional.of(user)))
                        .call(() -> call(action, new Call(Map.of(), Optional.empty(), Optional.empty(), "127.0.0.1"), request));
            } else {
                Request explicitRequest = null;
                var sent = new ArrayList<>();
                for (var argument : arguments) {
                    if (argument instanceof Request req && action.takes(Request.class) && explicitRequest == null) explicitRequest = req;
                    else if (argument instanceof Paging paging) sent.addAll(PagingModel.sent(paging, action.method().getReturnType() == Slice.class));
                    else sent.add(argument);
                }
                if (sent.size() != action.fields().list().size()) {
                    throw new IllegalArgumentException(action.name() + " takes " + action.fields().list().size() + " arguments besides Job, User and Request, and got " + sent.size());
                }
                var json = ScopedValue.where(Uploads.STORE, files).where(Uploads.CALLER, Optional.of(user))
                        .call(() -> JsonCodec.parseObject(JsonCodec.print(action.fields().toJson(sent.toArray()))));
                var key = action.write() ? Optional.of(UUID.randomUUID().toString()) : Optional.<String>empty();
                var req = explicitRequest;
                var ip = req != null && !req.ip().isEmpty() ? req.ip() : "127.0.0.1";
                answer = ScopedValue.where(Logs.CONFIG, logsConfig)
                        .where(Logs.CONTEXT, Logs.userContext(Optional.of(user)))
                        .call(() -> req != null
                                ? call(action, new Call(json, key, Optional.of(user), ip), req)
                                : call(action, new Call(json, key, Optional.of(user), ip)));
            }
            return ScopedValue.where(Uploads.STORE, files).call(() -> switch (answer) {
                case Answer.Responded(var response) -> response;
                case Answer.FileReply(var upload) -> upload;
                case Answer.Done(var done) -> Types.fromRecord(action.result(), JsonCodec.parse(done), "result");
                case Answer.NotOver job -> resultWhenAtRest(job.job())
                        .map(text -> Types.fromRecord(action.result(), JsonCodec.parse(text), "result")).orElse(null);
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Optional<String> resultWhenAtRest(long id) throws Exception {
        awaitRest();
        var job = database.statement(() -> jobs.journal().find(id)).orElseThrow();
        return switch (job.state()) {
            case DONE -> job.result();
            case FAILED -> throw Problems.read(job.result().orElseThrow());
            case WORKING, ASKING, LISTENING, SLEEPING, UNSET, STUCK -> Optional.empty();
        };
    }

    public void close(Consumer<Instant> stopHttp) {
        if (Database.CURRENT.isBound() || Database.READABLE.isBound() || jobs.isRunning(Thread.currentThread())) {
            throw new IllegalStateException("An action cannot close the Blade that runs it, because closing waits for "
                    + "running actions. Close it from outside.");
        }
        if (closed.getAndSet(true)) return;
        var deadline = Instant.now().plus(MAX_CLOSE);
        events.closeAll();
        var httpStop = CompletableFuture.runAsync(() -> stopHttp.accept(deadline), Thread::startVirtualThread);
        try {
            jobs.close(deadline);
            loop.stop();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        loop.leave();
        httpStop.join();
        if (telemetry != null) telemetry.close();
        database.close();
        afterClose.run();
        if (!strangers.isEmpty()) throw new Stranger(String.join("\n", strangers));
    }
}
