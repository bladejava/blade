package dev.bladejava.cli;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.ProcessBuilder.Redirect;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.zip.ZipFile;

/**
 * Opens psql (or executes SQL via JDBC) against the local database, and resets it from db/*.sql + sample.sql.
 */
final class Db {
    private static final Pattern MIGRATION = Pattern.compile("[0-9]{3}.*\\.sql");
    private static final Path DB_DIR = Path.of("src", "main", "resources", "db");

    private Db() {}

    static int run(String[] args) throws IOException, InterruptedException {
        if (args.length > 0 && args[0].equals("reset")) {
            if (args.length != 1) throw new Main.Failure("Usage: blade db reset");
            reset();
            return 0;
        }
        String sql = null;
        for (int i = 0; i < args.length; i++) {
            var arg = args[i];
            if (arg.equals("--sql")) {
                if (i + 1 >= args.length) throw new Main.Failure("Missing SQL after --sql.\nUsage: blade db [--sql <sql>|reset]");
                sql = args[++i];
            } else if (arg.startsWith("--sql=")) {
                sql = arg.substring("--sql=".length());
            } else {
                throw new Main.Failure("Unknown option for blade db: " + arg + "\nUsage: blade db [--sql <sql>|reset]");
            }
        }
        return query(sql);
    }

    private static int query(String sql) throws IOException, InterruptedException {
        Postgres started = null;
        try {
            String jdbc;
            var given = System.getenv("DATABASE_URL");
            if (given != null && !given.isBlank()) {
                jdbc = Postgres.jdbcUrl(given);
            } else {
                var data = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
                var running = Postgres.runningUrl(data);
                if (running.isPresent()) {
                    jdbc = running.get();
                } else {
                    started = Postgres.in(data);
                    jdbc = started.start();
                }
            }

            if (sql != null) {
                return executeSqlText(jdbc, sql);
            }
            if (System.console() == null) {
                var stdinSql = new String(System.in.readAllBytes(), StandardCharsets.UTF_8);
                return stdinSql.isBlank() ? 0 : executeSqlText(jdbc, stdinSql);
            }
            var psql = Build.findExecutable("psql");
            if (psql != null) {
                return execPsql(psql, jdbc);
            }
            return repl(jdbc);
        } finally {
            if (started != null) started.stop();
        }
    }

    private static int execPsql(String psql, String jdbc) throws IOException, InterruptedException {
        var uri = URI.create(jdbc.substring("jdbc:".length()));
        var command = new ArrayList<>(List.of(psql));
        if (uri.getHost() != null) command.addAll(List.of("-h", uri.getHost()));
        if (uri.getPort() > 0) command.addAll(List.of("-p", String.valueOf(uri.getPort())));
        var user = queryParam(uri.getRawQuery(), "user");
        var password = queryParam(uri.getRawQuery(), "password");
        if (user != null) command.addAll(List.of("-U", user));
        var db = uri.getPath() == null || uri.getPath().length() <= 1 ? "postgres" : uri.getPath().substring(1);
        command.addAll(List.of("-d", db));
        var builder = new ProcessBuilder(command).redirectInput(Redirect.INHERIT)
                .redirectOutput(Redirect.INHERIT).redirectError(Redirect.INHERIT);
        if (password != null) builder.environment().put("PGPASSWORD", password);
        return builder.start().waitFor();
    }

    private static String queryParam(String query, String key) {
        if (query == null) return null;
        for (var pair : query.split("&")) {
            var parts = pair.split("=", 2);
            if (parts.length == 2 && parts[0].equals(key)) return parts[1];
        }
        return null;
    }

    private static int repl(String jdbc) throws IOException {
        try (var conn = DriverManager.getConnection(jdbc);
                var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            IO.println("Connected to local Postgres (type \\dt to list tables, \\q to quit).");
            var buf = new StringBuilder();
            while (true) {
                System.out.print(buf.isEmpty() ? "blade=# " : "blade-# ");
                System.out.flush();
                var line = reader.readLine();
                if (line == null) break;
                var trimmed = line.strip();
                if (buf.isEmpty() && trimmed.equals("\\q")) break;
                if (buf.isEmpty() && trimmed.equals("\\dt")) {
                    runStatement(conn, "select tablename as table_name from pg_tables where schemaname = 'public' order by tablename");
                    continue;
                }
                buf.append(line).append('\n');
                if (trimmed.endsWith(";")) {
                    runStatement(conn, buf.toString());
                    buf.setLength(0);
                }
            }
            return 0;
        } catch (SQLException e) {
            throw new Main.Failure("Database error: " + e.getMessage());
        }
    }

    private static int executeSqlText(String jdbc, String sql) {
        try (var conn = DriverManager.getConnection(jdbc)) {
            return runStatement(conn, sql) ? 0 : 1;
        } catch (SQLException e) {
            System.err.println(e.getMessage());
            return 1;
        }
    }

    private static boolean runStatement(Connection conn, String sql) {
        try (var st = conn.createStatement()) {
            boolean hasResult = st.execute(sql);
            while (true) {
                if (hasResult) {
                    try (var rs = st.getResultSet()) {
                        printResultSet(rs);
                    }
                } else {
                    int count = st.getUpdateCount();
                    if (count < 0) break;
                    IO.println("OK (" + count + ")");
                }
                hasResult = st.getMoreResults();
            }
            return true;
        } catch (SQLException e) {
            System.err.println(e.getMessage());
            return false;
        }
    }

    private static void printResultSet(ResultSet rs) throws SQLException {
        var meta = rs.getMetaData();
        int cols = meta.getColumnCount();
        var headers = new String[cols];
        for (int c = 1; c <= cols; c++) headers[c - 1] = meta.getColumnLabel(c);
        IO.println(String.join("\t", headers));
        while (rs.next()) {
            var row = new String[cols];
            for (int c = 1; c <= cols; c++) row[c - 1] = String.valueOf(rs.getObject(c));
            IO.println(String.join("\t", row));
        }
    }

    private record SavedSettings(List<String> columnDefs, List<String> columnNames, List<Object[]> rows) {}

    private static void reset() throws IOException, InterruptedException {
        Postgres started = null;
        try {
            String jdbc;
            var given = System.getenv("DATABASE_URL");
            if (given != null && !given.isBlank()) {
                jdbc = Postgres.jdbcUrl(given);
            } else {
                var data = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
                started = Postgres.in(data);
                jdbc = started.start();
            }

            var tablesSql = findBladeTablesSql();
            try (var conn = DriverManager.getConnection(jdbc)) {
                var saved = saveSettingsIfPresent(conn);
                try (var st = conn.createStatement()) {
                    st.execute("drop schema if exists public cascade; create schema public;");
                    if (tablesSql.isPresent()) st.execute(tablesSql.get());
                }

                var migrations = migrationFiles();
                for (var file : migrations) {
                    var name = file.getFileName().toString();
                    var sql = Files.readString(file).strip();
                    if (!sql.isEmpty()) {
                        try (var st = conn.createStatement()) {
                            st.execute(sql);
                        }
                    }
                    if (tablesSql.isPresent()) {
                        try (var ps = conn.prepareStatement("insert into blade_change(name, sql) values(?, ?)")) {
                            ps.setString(1, name);
                            ps.setString(2, sql);
                            ps.executeUpdate();
                        }
                    }
                }

                int sampleCount = 0;
                var sample = DB_DIR.resolve("sample.sql");
                if (Files.isRegularFile(sample)) {
                    var sql = Files.readString(sample).strip();
                    if (!sql.isEmpty()) {
                        try (var st = conn.createStatement()) {
                            st.execute(sql);
                        }
                        sampleCount = 1;
                    }
                }

                int restored = restoreSettings(conn, saved);
                IO.println("Database reset complete: " + migrations.size() + " migration(s)"
                        + (sampleCount > 0 ? ", sample.sql" : "")
                        + (saved.isPresent() ? ", kept " + restored + " blade_settings row(s)" : "")
                        + ".");
            } catch (SQLException e) {
                throw new Main.Failure("Database reset failed: " + e.getMessage());
            }
        } finally {
            if (started != null) started.stop();
        }
    }

    private static List<Path> migrationFiles() throws IOException {
        if (!Files.isDirectory(DB_DIR)) return List.of();
        try (var files = Files.list(DB_DIR)) {
            return files.filter(Files::isRegularFile)
                    .filter(p -> MIGRATION.matcher(p.getFileName().toString()).matches())
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    private static Optional<String> findBladeTablesSql() throws IOException, InterruptedException {
        var pom = Path.of("pom.xml");
        if (!Files.isRegularFile(pom) || !Files.readString(pom).contains("blade")) return Optional.empty();
        var list = Files.createTempFile("blade-db-", ".classpath");
        try {
            if (Maven.run("-q", "-DincludeScope=runtime", "-Dmdep.outputFile=" + list,
                    "org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath") != 0) {
                return Optional.empty();
            }
            var entries = Arrays.stream(Files.readString(list).strip().split(File.pathSeparator))
                    .filter(s -> !s.isEmpty()).map(Path::of).toList();
            for (var entry : entries) {
                if (Files.isDirectory(entry)) {
                    var p = entry.resolve("dev/bladejava/internal/data/tables.sql");
                    if (Files.isRegularFile(p)) return Optional.of(Files.readString(p));
                } else if (Files.isRegularFile(entry) && entry.toString().endsWith(".jar")) {
                    try (var zip = new ZipFile(entry.toFile())) {
                        var ze = zip.getEntry("dev/bladejava/internal/data/tables.sql");
                        if (ze != null) {
                            try (var in = zip.getInputStream(ze)) {
                                return Optional.of(new String(in.readAllBytes(), StandardCharsets.UTF_8));
                            }
                        }
                    }
                }
            }
        } finally {
            Files.deleteIfExists(list);
        }
        return Optional.empty();
    }

    private static Optional<SavedSettings> saveSettingsIfPresent(Connection conn) throws SQLException {
        try (var st = conn.createStatement();
                var rs = st.executeQuery("select to_regclass('public.blade_settings') is not null")) {
            rs.next();
            if (!rs.getBoolean(1)) return Optional.empty();
        }
        var defs = new ArrayList<String>();
        var names = new ArrayList<String>();
        try (var st = conn.createStatement();
                var rs = st.executeQuery("""
                        select a.attname, format_type(a.atttypid, a.atttypmod), a.attnotnull
                        from pg_attribute a
                        where a.attrelid = 'public.blade_settings'::regclass
                          and a.attnum > 0 and not a.attisdropped
                        order by a.attnum""")) {
            while (rs.next()) {
                var col = rs.getString(1);
                var type = rs.getString(2);
                boolean notNull = rs.getBoolean(3);
                names.add(col);
                defs.add(quoteIdent(col) + " " + type + (notNull ? " not null" : ""));
            }
        }
        var rows = new ArrayList<Object[]>();
        try (var st = conn.createStatement();
                var rs = st.executeQuery("select * from public.blade_settings")) {
            while (rs.next()) {
                var row = new Object[names.size()];
                for (int i = 0; i < names.size(); i++) row[i] = rs.getObject(i + 1);
                rows.add(row);
            }
        }
        return Optional.of(new SavedSettings(defs, names, rows));
    }

    private static int restoreSettings(Connection conn, Optional<SavedSettings> saved) throws SQLException {
        if (saved.isEmpty()) return 0;
        var s = saved.get();
        try (var st = conn.createStatement()) {
            st.execute("create table if not exists public.blade_settings(" + String.join(", ", s.columnDefs) + ")");
        }
        if (s.rows.isEmpty()) return 0;
        var cols = s.columnNames.stream().map(Db::quoteIdent).reduce((a, b) -> a + ", " + b).orElse("");
        var placeholders = s.columnNames.stream().map(_ -> "?").reduce((a, b) -> a + ", " + b).orElse("");
        var insert = "insert into public.blade_settings(" + cols + ") values(" + placeholders + ") on conflict do nothing";
        try (var ps = conn.prepareStatement(insert)) {
            for (var row : s.rows) {
                for (int i = 0; i < row.length; i++) ps.setObject(i + 1, row[i]);
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return s.rows.size();
    }

    private static String quoteIdent(String ident) {
        return "\"" + ident.replace("\"", "\"\"") + "\"";
    }
}
