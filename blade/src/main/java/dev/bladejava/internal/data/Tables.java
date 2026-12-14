package dev.bladejava.internal.data;

import dev.bladejava.Blade;
import dev.bladejava.internal.model.Logs;

import java.io.IOException;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Brings the tables up to the program, and checks all SQL against them.
 * Each file is one transaction, which is undone when a running version or the program itself could not work with it.
 */
public final class Tables {
    private static final long LOCK = 0x626c616465L; // any number, the same on every server
    private static final String MAX_WAIT = "10s";
    /** Those of other versions that run now. */
    public static final String ALIVE = "seen_at > clock_timestamp() - interval '20 seconds'";

    private final Connection connection;
    private final String programName;
    private final Map<String, String> changes;
    private final Collection<Rules.Found> queries;
    private final Optional<String> force; // the one file that may destroy data or break the running version
    private final List<String> mistakes;
    private Losses losses;

    private Tables(Connection connection, String programName, Map<String, String> changes, Collection<Rules.Found> queries, Optional<String> force, List<String> mistakes) {
        this.connection = connection;
        this.programName = programName;
        this.changes = changes;
        this.queries = queries;
        this.force = force;
        this.mistakes = mistakes;
    }

    /** Fails with the mistakes that were found before, and all that are found here. */
    public static void prepare(Database database, String programName, Map<String, String> changes, Collection<Rules.Found> queries, Optional<String> force, List<String> mistakes) {
        try (var connection = database.connect()) {
            connection.setNetworkTimeout(Runnable::run, 0); // a change may take long
            connection.setAutoCommit(false);
            new Tables(connection, programName, changes, queries, force, mistakes).makeAll();
        } catch (SQLException e) {
            mistakes.add("55P03".equals(e.getSQLState()) ? "Another server or program has locked the tables for more than " + MAX_WAIT + ". Start again later."
                    : "Cannot prepare the database: " + e.getMessage());
            fail(mistakes);
        }
    }

    private void makeAll() throws SQLException {
        checkServer();
        boolean done = false;
        while (!done) {
            Database.execute(connection, "set local lock_timeout = '" + MAX_WAIT + "'");
            Database.execute(connection, "select pg_advisory_xact_lock(" + LOCK + ")");
            if (losses == null) losses = new Losses(connection); // before Blade makes its own tables, so a new database is empty
            var made = made();
            checkProgram();
            checkOwner(made);
            checkUnedited(made);
            var missing = changes.keySet().stream().filter(name -> !made.containsKey(name)).toList();
            if (!missing.isEmpty()) make(missing.getFirst());
            done = missing.size() < 2;
            if (done) checkOwnQueries(!changes.keySet().containsAll(made.keySet()));
            if (mistakes.isEmpty()) connection.commit();
            else if (done || isBroken()) { // otherwise goes on without a commit, to find all mistakes
                connection.rollback();
                fail(mistakes);
            }
        }
    }

    private static void fail(List<String> mistakes) {
        throw new IllegalStateException(String.join("\n", mistakes));
    }

    private void checkServer() throws SQLException {
        if (connection.getMetaData().getDatabaseMajorVersion() < 16) {
            throw new IllegalStateException("This is Postgres " + connection.getMetaData().getDatabaseProductVersion() + ". Blade needs 16 or newer.");
        }
        if (one("select pg_is_in_recovery()::text").equals("true")) {
            throw new IllegalStateException("This database is a copy that can only be read. DATABASE_URL must point to the primary.");
        }
    }

    private String one(String sql) throws SQLException {
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    /** The files that were run, with their text. The first time, this makes Blade's own tables. */
    private Map<String, String> made() throws SQLException {
        if (one("select (to_regclass('blade_change') is null)::text").equals("true")) {
            Database.execute(connection, ownTables());
        } else {
            Database.execute(connection, """
                    create table if not exists blade_meta(key text primary key, value text not null);
                    alter table blade_job add column if not exists request text;
                    create index if not exists blade_job_done_ended_at_idx on blade_job(ended_at) where state = 'DONE';
                    alter table blade_oauth_state add column if not exists invite text;
                    alter table blade_oauth_state add column if not exists code_verifier text;
                    alter table blade_oauth_state add column if not exists nonce text;
                    create table if not exists blade_oauth_client(client_id text primary key, name text not null, redirect_uris text[] not null, created_at timestamptz not null default now());
                    create table if not exists blade_oauth_code(hash text primary key, client_id text not null, client_name text not null, redirect_uri text not null, person bigint not null references blade_user on delete cascade, code_challenge text not null, scope text not null default '', expires_at timestamptz not null, created_at timestamptz not null default now());
                    create table if not exists blade_oauth_token(id bigint generated always as identity primary key, person bigint not null references blade_user on delete cascade, client_id text not null, client_name text not null, hash text not null unique, scope text not null default '', created_at timestamptz not null default now(), last_used_at timestamptz, expires_at timestamptz not null, revoked_at timestamptz);
                    alter table blade_file add column if not exists storage_key text;
                    alter table blade_file add column if not exists is_public boolean not null default false;
                    alter table blade_user add column if not exists email_verified_at timestamptz;
                    create table if not exists blade_email_code(id bigint generated always as identity primary key, email text not null, code_hash text not null, link_hash text not null unique, name text, invite text, attempts int not null default 0, expires_at timestamptz not null, used_at timestamptz, created_at timestamptz not null default now());
                    create index if not exists blade_email_code_email_idx on blade_email_code(email) where used_at is null;
                    create index if not exists blade_email_code_expires_at_idx on blade_email_code(expires_at)""");
            if (one("select (to_regclass('blade_file_usage') is null)::text").equals("true")) {
                Database.execute(connection, fileUsage());
                Database.execute(connection, "insert into blade_file_usage(owner, bytes) select owner, sum(size) from blade_file group by owner");
            }
        }
        var made = new HashMap<String, String>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery("select name, sql from blade_change")) {
            while (rows.next()) made.put(rows.getString(1), rows.getString(2));
        }
        return made;
    }

    /** The part of tables.sql that counts the bytes of each owner, for a database made before it. */
    private static String fileUsage() {
        var all = ownTables();
        var end = "execute function blade_file_usage();";
        int start = all.indexOf("create table blade_file_usage");
        return all.substring(start, all.indexOf(end, start) + end.length());
    }

    /** Refuses starting a different Blade program on a schema that already belongs to another program. */
    private void checkProgram() throws SQLException {
        String existing = null;
        try (var statement = connection.createStatement();
             var rows = statement.executeQuery("select value from blade_meta where key = 'program_name'")) {
            if (rows.next()) existing = rows.getString(1);
        }
        if (existing == null) {
            try (var statement = connection.prepareStatement(
                    "insert into blade_meta(key, value) values('program_name', ?) on conflict (key) do nothing")) {
                statement.setString(1, programName);
                statement.executeUpdate();
            }
            return;
        }
        if (!existing.equals(programName)) {
            mistakes.add("This Postgres schema already belongs to Blade program '" + existing
                    + "', so '" + programName + "' cannot start on it. Create a separate database or schema for '"
                    + programName + "' (for example, ?currentSchema=" + programName + " in DATABASE_URL).");
            connection.rollback();
            fail(mistakes);
        }
    }

    private static String ownTables() {
        try (var in = Tables.class.getResourceAsStream("tables.sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read tables.sql from the Blade jar", e);
        }
    }

    /** A version with a file less or more is the same program, so only one that shares nothing is another. */
    private void checkOwner(Map<String, String> made) {
        if (!made.isEmpty() && !changes.isEmpty() && Collections.disjoint(made.keySet(), changes.keySet())) {
            mistakes.add("db/ has nothing in common with this database, which was made from " + made.keySet().stream().sorted().toList()
                    + ". It belongs to another program. Each needs its own database.");
        }
    }

    private void checkUnedited(Map<String, String> made) {
        changes.forEach((name, sql) -> {
            if (made.containsKey(name) && !made.get(name).equals(sql)) {
                mistakes.add("db/" + name + " has already run and must stay as it was. Put it back and add a new file. If it was never released, "
                        + "run `blade db reset`.");
            }
        });
    }

    private void make(String name) throws SQLException {
        var sql = changes.get(name);
        if (Query.touchesOwnTables(sql)) mistakes.add("db/" + name + ": Names that start with blade_ are for Blade's own tables. Only `references blade_user` is allowed.");
        boolean forced = force.filter(name::equals).isPresent();
        if (isBroken()) return;
        var lost = List.<String>of();
        var columns = losses.columns();
        try {
            if (Losses.endsTransaction(sql)) {
                mistakes.add("db/" + name + ": Each file is one transaction, which Blade begins and ends. Remove begin, commit, rollback and savepoint from it.");
                return;
            }
            if (forced) Database.execute(connection, sql);
            else lost = losses.run(sql);
        } catch (SQLException e) {
            if ("55P03".equals(e.getSQLState())) throw e;
            mistakes.add("db/" + name + " failed: " + e.getMessage());
            return;
        }
        if (!lost.isEmpty()) {
            mistakes.add("db/" + name + " would destroy data: " + String.join("; ", lost) + ". It was undone. If that is what you want, "
                    + "start once with BLADE_FORCE_DB=" + name + ". To keep the data, copy it first, or add before you remove.");
            return;
        }
        // Only a version that runs now can be kept from adding rows, so an empty or stopped database takes the file without BLADE_FORCE_DB.
        var needed = forced || !aVersionRuns() ? Optional.<String>empty() : losses.newColumnWithoutDefault(columns);
        if (needed.isPresent()) {
            mistakes.add("db/" + name + ": " + needed.get() + " is not null and has no default, so the version that is running during a release could add no "
                    + "more rows. Give it a default now, and drop the default in the next release. BLADE_FORCE_DB=" + name + " runs it all the same.");
            return;
        }
        try (var statement = connection.prepareStatement("insert into blade_change(name, sql) values(?, ?)")) {
            statement.setString(1, name);
            statement.setString(2, sql);
            statement.executeUpdate();
        }
        if (!forced) checkRunningVersions(name);
    }

    private boolean aVersionRuns() throws SQLException {
        return one("select exists (select from blade_server where " + ALIVE + ")::text").equals("true");
    }

    private void checkRunningVersions(String name) throws SQLException {
        var running = new ArrayList<Query>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(
                "select sql from blade_build where id in (select build from blade_server where " + ALIVE + ")")) {
            while (rows.next()) running.addAll(Query.parse(rows.getString(1)));
        }
        for (var query : running) {
            query.mistake(connection).ifPresent(mistake -> mistakes.add("db/" + name + " would break the version that is running now. Its SQL: "
                    + query.sql() + "\n    " + mistake + ".\n    Only add in this release, and remove in the next. BLADE_FORCE_DB=" + name + " runs it all the same."));
        }
    }

    private void checkOwnQueries(boolean tablesAreNewer) throws SQLException {
        if (isBroken()) return;
        for (var found : queries) {
            var mistake = found.query().mistake(connection);
            if (mistake.isEmpty() && !tablesAreNewer) mistake = found.query().extraColumns(connection);
            if (mistake.isEmpty()) continue;
            var text = found.where() + " has SQL that does not fit the tables: " + found.query().sql() + "\n    " + mistake.get() + ".";
            if (tablesAreNewer) Logs.LOG.log(Level.WARNING, "The tables are newer than this version. {0}", text);
            else mistakes.add(text);
        }
    }

    /** After a statement failed, Postgres refuses all others until the rollback. */
    private boolean isBroken() {
        return mistakes.stream().anyMatch(mistake -> mistake.startsWith("db/"));
    }
}
