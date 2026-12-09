package dev.bladejava.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End-to-end tests for {@code blade replay <job-id>} against a real Postgres instance.
 */
class ReplayTest {
    private static final Path HOME = Path.of("target", "test-home").toAbsolutePath();

    @TempDir
    Path dir;

    private record Result(int code, String output) {}

    @Test
    void replaysJobPrintsDiagnosisGeneratesCompilableJUnitTestAndHandlesMissingJob() throws Exception {
        var tablesSql = Files.readString(
                Path.of("../blade/src/main/resources/dev/bladejava/internal/data/tables.sql"),
                StandardCharsets.UTF_8);

        var envDb = System.getenv("DATABASE_URL");
        Postgres localPg = null;
        String adminUrl;
        String testDbName = "blade_replay_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String targetDbUrl;
        try {
            if (envDb != null && !envDb.isBlank()) {
                adminUrl = envDb;
                targetDbUrl = withDatabase(adminUrl, testDbName);
                try (var conn = DriverManager.getConnection(Postgres.jdbcUrl(adminUrl));
                     var st = conn.createStatement()) {
                    st.execute("create database " + testDbName);
                }
            } else {
                localPg = Postgres.in(dir.resolve("pg-data"));
                adminUrl = localPg.start();
                targetDbUrl = adminUrl;
                testDbName = null;
            }

            long jobId;
            try (var conn = DriverManager.getConnection(Postgres.jdbcUrl(targetDbUrl));
                 var st = conn.createStatement()) {
                st.execute(tablesSql);

                long userId;
                try (var rs = st.executeQuery(
                        "insert into blade_user(name, email) values('Ann', 'ann@example.com') returning id")) {
                    rs.next();
                    userId = rs.getLong(1);
                }

                var callerJson = "{\"id\":" + userId + ",\"name\":\"Ann\",\"email\":\"ann@example.com\",\"admin\":false,\"guest\":false,\"roles\":[]}";
                var inputJson = "{\"orderId\":42,\"reason\":\"damaged item\",\"api_key\":\"sk-super-secret-value\","
                        + "\"note\":\"Line 1\\nLine 2 \\\"quoted\\\" */ break-comment\"}";
                try (var ps = conn.prepareStatement("""
                        insert into blade_job(action, key, person, caller, input, state, reason, cure, result)
                        values('support.refund', 'idem-refund-42', ?, ?, ?, 'STUCK',
                               'Stripe checkout timed out after 5 tries', 'RETRY',
                               '{"status":502,"code":"stripe_timeout","message":"Gateway timed out"}')
                        returning id""")) {
                    ps.setLong(1, userId);
                    ps.setString(2, callerJson);
                    ps.setString(3, inputJson);
                    try (var rs = ps.executeQuery()) {
                        rs.next();
                        jobId = rs.getLong(1);
                    }
                }

                try (var ps = conn.prepareStatement("""
                        insert into blade_step(job, position, kind, name, input, state, result, tries)
                        values(?, ?, ?, ?, ?, ?, ?, ?)""")) {
                    // Step 0: SAVE
                    insertStep(ps, jobId, 0, "SAVE", "loadOrder", "[42]", "DONE", "{\"id\":42,\"total\":99}", 0);
                    // Step 1: RETRY think -> tool call (with nested list & map args)
                    insertStep(ps, jobId, 1, "RETRY", "think", "[\"\",\"Refund order 42\",0]", "DONE",
                            "{\"text\":\"\",\"toolCalls\":[{\"id\":\"tc_1\",\"name\":\"support_lookupPolicy\","
                                    + "\"arguments\":{\"topic\":\"returns\",\"tags\":[\"vip\"],\"meta\":{\"region\":\"us\",\"flags\":[]}}}],"
                                    + "\"model\":\"claude-sonnet-4-5\",\"inputTokens\":120,\"outputTokens\":35,\"durationMs\":610}", 0);
                    // Step 2: RETRY think -> final text
                    insertStep(ps, jobId, 2, "RETRY", "think", "[\"\",\"Refund order 42\",1]", "DONE",
                            "{\"text\":\"Approved refund for order #42.\\nPlease check your email.\",\"toolCalls\":[],"
                                    + "\"model\":\"claude-sonnet-4-5\",\"inputTokens\":210,\"outputTokens\":28,\"durationMs\":490}", 0);
                    // Step 3: ASK approved
                    insertStep(ps, jobId, 3, "ASK", "Approve refund of $99?", "[null,null]", "DONE", "true", 0);
                    // Step 4: RETRY failed
                    insertStep(ps, jobId, 4, "RETRY", "stripeCharge", "[42,{\"secret_token\":\"tok_live_999\"}]", "PROBLEM",
                            "{\"status\":502,\"code\":\"stripe_timeout\",\"message\":\"Gateway timed out\"}", 5);
                }

                try (var ps = conn.prepareStatement("""
                        insert into blade_model_call(job, step_position, person, guest, model, input_tokens, output_tokens, duration_ms)
                        values(?, ?, ?, false, ?, ?, ?, ?)""")) {
                    ps.setLong(1, jobId);
                    ps.setInt(2, 1);
                    ps.setLong(3, userId);
                    ps.setString(4, "claude-sonnet-4-5");
                    ps.setInt(5, 120);
                    ps.setInt(6, 35);
                    ps.setLong(7, 610L);
                    ps.executeUpdate();

                    ps.setLong(1, jobId);
                    ps.setInt(2, 2);
                    ps.setLong(3, userId);
                    ps.setString(4, "claude-sonnet-4-5");
                    ps.setInt(5, 210);
                    ps.setInt(6, 28);
                    ps.setLong(7, 490L);
                    ps.executeUpdate();
                }
            }

            // Prepare a project directory with a package so default output goes to src/test/java/desk/ReplayJob<id>Test.java
            var project = dir.resolve("desk-app");
            var supportSrc = project.resolve("src/main/java/desk/Support.java");
            Files.createDirectories(supportSrc.getParent());
            Files.writeString(supportSrc, "package desk;\nclass Support {}\n", StandardCharsets.UTF_8);

            // 1. Run `blade replay <jobId> --db <targetDbUrl>`
            var res = run(project, "replay", String.valueOf(jobId), "--db", targetDbUrl);
            assertEquals(0, res.code, res.output);

            // Verify diagnostic summary
            assertTrue(res.output.contains("Blade Job Replay: #" + jobId), res.output);
            assertTrue(res.output.contains("Action:   support.refund"), res.output);
            assertTrue(res.output.contains("State:    STUCK"), res.output);
            assertTrue(res.output.contains("Ann"), res.output);
            assertTrue(res.output.contains("[0] SAVE loadOrder [DONE]"), res.output);
            assertTrue(res.output.contains("[1] RETRY think [DONE]"), res.output);
            assertTrue(res.output.contains("[4] RETRY stripeCharge [PROBLEM] tries=5"), res.output);
            assertTrue(res.output.contains("claude-sonnet-4-5"), res.output);
            assertTrue(res.output.contains("330 in + 63 out = 393"), res.output);
            assertTrue(res.output.contains("1100 ms"), res.output);
            assertTrue(res.output.contains("[REDACTED]"), res.output);
            assertFalse(res.output.contains("sk-super-secret-value"), "Sensitive input leaked to stdout:\n" + res.output);
            assertFalse(res.output.contains("tok_live_999"), "Sensitive step input leaked to stdout:\n" + res.output);

            // Verify generated JUnit 5 test file
            var generatedPath = project.resolve("src/test/java/desk/ReplayJob" + jobId + "Test.java");
            assertTrue(Files.isRegularFile(generatedPath), "Expected generated test at " + generatedPath);
            var generated = Files.readString(generatedPath, StandardCharsets.UTF_8);
            assertTrue(generated.contains("package desk;"), generated);
            assertTrue(generated.contains("class ReplayJob" + jobId + "Test"), generated);
            assertTrue(generated.contains("Model.of("), generated);
            assertTrue(generated.contains("Model.calls(\"lookupPolicy\", \"returns\", List.of(\"vip\"), Map.ofEntries("), generated);
            assertTrue(generated.contains("Model.says(\"Approved refund for order #42.\\nPlease check your email.\")"), generated);
            assertTrue(generated.contains("blade.answer(true);"), generated);
            assertTrue(generated.contains("/api/support/refund"), generated);
            assertTrue(generated.contains("./blade check"), generated);
            assertTrue(generated.contains("[REDACTED]"), generated);
            assertFalse(generated.contains("sk-super-secret-value"), "Sensitive input leaked to test:\n" + generated);

            // Verify javac compiles the generated JUnit 5 test cleanly!
            compileJava(generatedPath, dir.resolve("compiled-default"));

            // 2. Verify --out custom path also generates and compiles with matching class name, and DATABASE_URL env works
            var customOut = dir.resolve("custom/CustomRefundReplayTest.java");
            var customRes = runWithDbEnv(project, targetDbUrl, "replay", String.valueOf(jobId), "--out=" + customOut);
            assertEquals(0, customRes.code, customRes.output);
            assertTrue(Files.isRegularFile(customOut));
            var customCode = Files.readString(customOut, StandardCharsets.UTF_8);
            assertTrue(customCode.contains("class CustomRefundReplayTest"), customCode);
            compileJava(customOut, dir.resolve("compiled-custom"));

            // 3. Verify missing job-id exits cleanly with code 1 and no stack trace
            var missing = run(project, "replay", "999999", "--db", targetDbUrl);
            assertEquals(1, missing.code, missing.output);
            assertTrue(missing.output.contains("Job #999999 not found"), missing.output);
            assertFalse(missing.output.contains("\tat "), missing.output);

            // 4. Verify invalid/missing arguments fail cleanly
            var noArgs = run(project, "replay");
            assertEquals(1, noArgs.code, noArgs.output);
            assertTrue(noArgs.output.contains("Usage: blade replay"), noArgs.output);
            assertFalse(noArgs.output.contains("\tat "), noArgs.output);

            var badId = run(project, "replay", "not-a-number");
            assertEquals(1, badId.code, badId.output);
            assertTrue(badId.output.contains("Invalid job id"), badId.output);
            assertFalse(badId.output.contains("\tat "), badId.output);

            // 5. Verify DB remained untouched (read-only guarantee)
            try (var conn = DriverManager.getConnection(Postgres.jdbcUrl(targetDbUrl));
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select state, (select count(*) from blade_step where job = " + jobId + ") from blade_job where id = " + jobId)) {
                assertTrue(rs.next());
                assertEquals("STUCK", rs.getString(1));
                assertEquals(5, rs.getInt(2));
            }
        } finally {
            if (localPg != null) {
                localPg.stop();
            } else if (testDbName != null && envDb != null) {
                try (var conn = DriverManager.getConnection(Postgres.jdbcUrl(envDb));
                     var st = conn.createStatement()) {
                    st.execute("drop database if exists " + testDbName + " with (force)");
                } catch (Exception ignored) {
                    // best effort cleanup
                }
            }
        }
    }

    private static void insertStep(
            java.sql.PreparedStatement ps,
            long jobId,
            int pos,
            String kind,
            String name,
            String input,
            String state,
            String result,
            int tries) throws Exception {
        ps.setLong(1, jobId);
        ps.setInt(2, pos);
        ps.setString(3, kind);
        ps.setString(4, name);
        ps.setString(5, input);
        ps.setString(6, state);
        ps.setString(7, result);
        ps.setInt(8, tries);
        ps.executeUpdate();
    }

    private static void compileJava(Path javaFile, Path outDir) throws IOException {
        Files.createDirectories(outDir);
        var classpath = Path.of("../blade/target/classes").toAbsolutePath().normalize()
                + File.pathSeparator + System.getProperty("java.class.path");
        var errors = new ByteArrayOutputStream();
        var args = List.of("-proc:none", "-d", outDir.toString(), "-cp", classpath, javaFile.toString());
        int code = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertEquals(0, code, "javac failed for " + javaFile + ":\n" + errors + "\nSource:\n" + Files.readString(javaFile));
    }

    private static String withDatabase(String postgresUrl, String dbName) {
        var uri = URI.create(postgresUrl);
        var auth = uri.getRawUserInfo() == null ? "" : uri.getRawUserInfo() + "@";
        var port = uri.getPort() < 0 ? "" : ":" + uri.getPort();
        var query = uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery();
        return uri.getScheme() + "://" + auth + uri.getHost() + port + "/" + dbName + query;
    }

    private static Result run(Path cwd, String... args) throws IOException, InterruptedException {
        return runWithDbEnv(cwd, null, args);
    }

    private static Result runWithDbEnv(Path cwd, String databaseUrl, String... args) throws IOException, InterruptedException {
        var cmd = new ArrayList<String>();
        cmd.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        cmd.add("-Duser.home=" + HOME);
        cmd.add("-jar");
        cmd.add(Path.of("target", "blade-cli.jar").toAbsolutePath().toString());
        cmd.addAll(List.of(args));
        var pb = new ProcessBuilder(cmd).directory(cwd.toFile()).redirectErrorStream(true);
        if (databaseUrl != null) pb.environment().put("DATABASE_URL", databaseUrl);
        else pb.environment().remove("DATABASE_URL");
        pb.environment().remove("BLADE_DATA");
        pb.environment().remove("PORT");
        var p = pb.start();
        var out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return new Result(p.waitFor(), out);
    }
}
