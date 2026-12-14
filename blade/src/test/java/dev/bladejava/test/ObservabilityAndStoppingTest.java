package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Read;
import dev.bladejava.Secret;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Settings;
import dev.bladejava.User;
import dev.bladejava.Write;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Step 5 tests for structured logs, slow SQL, error aggregation + alerts, OTLP/HTTP traces, and SIGTERM graceful stopping. */
class ObservabilityAndStoppingTest {

    record Vault(Secret token) implements Settings {}

    static class LoggingApp {
        @Write(EVERYONE)
        String echoSecret(String secretArg) {
            Settings.get(Vault.class);
            LoggerFactory.getLogger("app.test").info("slf4j inside action");
            System.getLogger("app.test").log(System.Logger.Level.INFO, "syslogger inside action");
            Db.run("insert into note(text) values(?)", secretArg);
            return "RET_MARKER_XYZ";
        }

        @Read(EVERYONE)
        long slowQuery() {
            return Db.one(Long.class, "select count(*) from pg_sleep(0.05)");
        }

        @Write(ADMIN)
        String jobWork(Job job, User me, String secretJobArg) {
            job.save(this::beginPart);
            return job.save(this::savePart, secretJobArg);
        }

        void beginPart() {}

        String savePart(String secretJobArg) {
            LoggerFactory.getLogger("app.test").info("slf4j inside job step");
            Db.run("insert into note(text) values(?)", secretJobArg);
            return "JOB_RET_999";
        }

        @Read(EVERYONE)
        String explode() {
            throw new IllegalStateException("SECRET_STACK_DETAIL_BOOM");
        }
    }

    @Test
    void localLogsPrintReadableTextAndOnlineLogsPrintSingleLineJsonWithContextSlowSqlAndNoSecrets() throws Exception {
        var secret = new Secret("SECRET_KEY_VALUE_999");

        // 1) Local dev mode (online = false): plain text lines with request, user, job
        String localStdout;
        var dbLocal = Server.make("create table note(text text not null)").slowSql(Duration.ofMillis(20));
        var oldOut = System.out;
        var localBuf = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(localBuf, true, StandardCharsets.UTF_8));
            try (var blade = dbLocal.run(new LoggingApp(), new Vault(secret))) {
                var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
                assertEquals("\"RET_MARKER_XYZ\"", admin.post("/api/loggingApp/echoSecret", "{\"secretArg\":\"ARG_MARKER_123\"}").body());
                assertEquals("1", admin.get("/api/loggingApp/slowQuery").body());
                var jobRes = admin.post("/api/loggingApp/jobWork", "{\"secretJobArg\":\"ARG_JOB_777\"}", "k-log-1");
                assertTrue(jobRes.status() == 200 || jobRes.status() == 202);
                until(() -> admin.post("/api/loggingApp/jobWork", "{\"secretJobArg\":\"ARG_JOB_777\"}", "k-log-1").status() == 200);

                var errRes = TestSupport.get(blade.port(), "/api/loggingApp/explode");
                assertEquals(500, errRes.status);
                var reqIdHeader = errRes.header("request-id");
                assertNotNull(reqIdHeader);
                assertEquals(reqIdHeader, errRes.jsonObject().get("requestId"));
                assertFalse(errRes.body().contains("SECRET_STACK_DETAIL_BOOM"));
            }
        } finally {
            System.setOut(oldOut);
            dbLocal.drop();
            localStdout = localBuf.toString(StandardCharsets.UTF_8);
        }

        assertTrue(localStdout.contains("request POST /api/loggingApp/echoSecret 200"), localStdout);
        assertTrue(localStdout.contains("slf4j inside action") && localStdout.contains("request=") && localStdout.contains("user=1"), localStdout);
        assertTrue(localStdout.contains("syslogger inside action"), localStdout);
        assertTrue(localStdout.contains("slf4j inside job step") && localStdout.contains("job=1"), localStdout);
        assertTrue(localStdout.contains("slow_sql") && localStdout.contains("pg_sleep"), localStdout);
        assertTrue(localStdout.contains("step loggingApp.jobWork/savePart (save #1 -> done)"), localStdout);
        assertFalse(localStdout.contains("ARG_MARKER_123"), localStdout);
        assertFalse(localStdout.contains("RET_MARKER_XYZ"), localStdout);
        assertFalse(localStdout.contains("ARG_JOB_777"), localStdout);
        assertFalse(localStdout.contains("JOB_RET_999"), localStdout);
        assertFalse(localStdout.contains("SECRET_KEY_VALUE_999"), localStdout);

        // 2) Online mode (online = true): every stdout line is valid single-line JSON with request, user, job
        String onlineStdout;
        var dbOnline = Server.make("create table note(text text not null)")
                .online()
                .slowSql(Duration.ofMillis(20));
        var onlineBuf = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(onlineBuf, true, StandardCharsets.UTF_8));
            try (var blade = dbOnline.run(new LoggingApp(), new Vault(secret))) {
                var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
                assertEquals("\"RET_MARKER_XYZ\"", admin.post("/api/loggingApp/echoSecret", "{\"secretArg\":\"ARG_MARKER_123\"}").body());
                assertEquals("1", admin.get("/api/loggingApp/slowQuery").body());
                until(() -> admin.post("/api/loggingApp/jobWork", "{\"secretJobArg\":\"ARG_JOB_777\"}", "k-log-2").status() == 200);
                assertEquals(500, TestSupport.get(blade.port(), "/api/loggingApp/explode").status);
            }
        } finally {
            System.setOut(oldOut);
            dbOnline.drop();
            onlineStdout = onlineBuf.toString(StandardCharsets.UTF_8);
        }

        var lines = onlineStdout.lines().filter(l -> !l.isBlank()).toList();
        assertFalse(lines.isEmpty());
        boolean sawRequest = false;
        boolean sawSlf4j = false;
        boolean sawJobStep = false;
        boolean sawSlowSql = false;
        for (String line : lines) {
            var obj = TestSupport.Json.asObject(TestSupport.Json.parse(line));
            assertTrue(obj.containsKey("request"), line);
            assertTrue(obj.containsKey("user"), line);
            assertTrue(obj.containsKey("job"), line);
            var kind = obj.get("kind");
            if ("request".equals(kind) && "/api/loggingApp/echoSecret".equals(obj.get("path"))) {
                assertNotNull(obj.get("request"));
                assertEquals(1L, TestSupport.Json.asLong(obj.get("user")));
                sawRequest = true;
            }
            if ("log".equals(kind) && "slf4j inside job step".equals(obj.get("message"))) {
                assertEquals(1L, TestSupport.Json.asLong(obj.get("job")));
                sawSlf4j = true;
            }
            if ("step".equals(kind) && "savePart".equals(obj.get("step"))) {
                assertEquals(1L, TestSupport.Json.asLong(obj.get("job")));
                sawJobStep = true;
            }
            // A busy runner can make any other statement slow too; only the pg_sleep one must be there.
            if ("slow_sql".equals(kind) && String.valueOf(obj.get("sql")).contains("pg_sleep")) {
                sawSlowSql = true;
            }
        }
        assertTrue(sawRequest, onlineStdout);
        assertTrue(sawSlf4j, onlineStdout);
        assertTrue(sawJobStep, onlineStdout);
        assertTrue(sawSlowSql, onlineStdout);
        assertFalse(onlineStdout.contains("ARG_MARKER_123"), onlineStdout);
        assertFalse(onlineStdout.contains("RET_MARKER_XYZ"), onlineStdout);
        assertFalse(onlineStdout.contains("ARG_JOB_777"), onlineStdout);
        assertFalse(onlineStdout.contains("JOB_RET_999"), onlineStdout);
        assertFalse(onlineStdout.contains("SECRET_KEY_VALUE_999"), onlineStdout);
    }

    record MissingCfg(String apiHost) implements Settings {}

    static class ErrorApp {
        @Read(EVERYONE)
        String firstCrash() {
            throw new IllegalStateException("first failure");
        }

        @Read(EVERYONE)
        String secondCrash() {
            throw new IllegalArgumentException("second failure");
        }
    }

    @Test
    void errorsAggregateByCodePlaceAlertOncePerNewPlaceAndAppearOnBladeAdminPage() throws Exception {
        BlockingQueue<String> alerts = new LinkedBlockingQueue<>();
        var alertServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        alertServer.createContext("/alert", ex -> {
            alerts.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(204, -1);
            ex.close();
        });
        alertServer.start();

        var db = Server.make().withoutAutoAdmin().alerts(URI.create("http://127.0.0.1:" + alertServer.getAddress().getPort() + "/alert"));
        try (var blade = db.run(new ErrorApp(), MissingCfg.class)) {
            // Startup missing setting alert uses the same sender
            String missingAlert = alerts.poll(5, TimeUnit.SECONDS);
            assertNotNull(missingAlert);
            assertTrue(missingAlert.contains("MissingCfg"), missingAlert);

            // Sign up browser admin and regular user
            var adminSignup = rawPost(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin@err.test\",\"password\":\"admin-pass-12345\"}");
            String adminCookie = adminSignup.header("set-cookie").split(";", 2)[0];
            String adminBearer = TestSupport.Json.asString(adminSignup.jsonObject().get("token"));

            var bobSignup = rawPost(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Bob\",\"email\":\"bob@err.test\",\"password\":\"bob-pass-1234567\"}");
            String bobCookie = bobSignup.header("set-cookie").split(";", 2)[0];

            // Trigger server error 1 twice, server error 2 once
            assertEquals(500, TestSupport.get(blade.port(), "/api/errorApp/firstCrash").status);
            assertEquals(500, TestSupport.get(blade.port(), "/api/errorApp/firstCrash").status);
            assertEquals(500, TestSupport.get(blade.port(), "/api/errorApp/secondCrash").status);

            // Trigger identical frontend error 3 times
            String clientPayload = "{\"message\":\"TypeError: x\",\"stack\":\"TypeError: x\\n    at Widget.tsx:12:4\",\"info\":\"render\",\"url\":\"/dash\"}";
            for (int i = 0; i < 3; i++) {
                assertEquals(204, TestSupport.postJson(blade.port(), "/api/blade/errors", clientPayload).status);
            }

            // Collect alerts: exactly 1 alert for firstCrash, 1 for secondCrash, 1 for Widget.tsx:12:4
            var collected = new ArrayList<String>();
            for (int i = 0; i < 3; i++) {
                String a = alerts.poll(5, TimeUnit.SECONDS);
                assertNotNull(a, "Expected 3 error alerts, got " + collected);
                collected.add(a);
            }
            Thread.sleep(250);
            assertTrue(alerts.isEmpty(), "Duplicate occurrences must not re-alert: " + alerts);
            assertEquals(1, collected.stream().filter(a -> a.contains("firstCrash")).count());
            assertEquals(1, collected.stream().filter(a -> a.contains("secondCrash")).count());
            assertEquals(1, collected.stream().filter(a -> a.contains("Widget.tsx:12:4")).count());

            // Non-admin & Bearer token rejected on /api/blade/admin/errors
            assertEquals(403, rawGet(blade.port(), bobCookie, "/api/blade/admin/errors").status);
            assertEquals(403, TestSupport.request(blade.port(), "GET", "/api/blade/admin/errors",
                    Map.of("Authorization", "Bearer " + adminBearer), null).status);

            // Admin browser cookie reads aggregated errors
            var res = rawGet(blade.port(), adminCookie, "/api/blade/admin/errors");
            assertEquals(200, res.status, res.body());
            var list = TestSupport.Json.asArray(res.jsonObject().get("errors"));
            assertEquals(3, list.size());

            var byPlace = new java.util.HashMap<String, Map<String, Object>>();
            for (var item : list) {
                var m = TestSupport.Json.asObject(item);
                byPlace.put(TestSupport.Json.asString(m.get("place")), m);
            }
            var clientErr = byPlace.get("at Widget.tsx:12:4");
            assertNotNull(clientErr, byPlace.keySet().toString());
            assertEquals("client", clientErr.get("source"));
            assertEquals(3L, TestSupport.Json.asLong(clientErr.get("count")));
            assertNotNull(clientErr.get("firstSeen"));
            assertNotNull(clientErr.get("lastSeen"));

            var serverErr1 = byPlace.entrySet().stream().filter(e -> e.getKey().contains("firstCrash")).findFirst().orElseThrow().getValue();
            assertEquals("server", serverErr1.get("source"));
            assertEquals(2L, TestSupport.Json.asLong(serverErr1.get("count")));

            // /blade HTML includes Errors tab
            var html = rawGet(blade.port(), adminCookie, "/blade").body();
            assertTrue(html.contains("data-tab=\"errors\"") && html.contains("/api/blade/admin/errors"));
        } finally {
            db.drop();
            alertServer.stop(0);
        }
    }

    static class TraceApp {
        @Read(EVERYONE)
        List<String> notes() {
            return Db.list(String.class, "select text from note order by text");
        }

        @Write(ADMIN)
        String askAgent(Job job, String q) {
            job.save(this::recordNote, q);
            return job.think(q);
        }

        void recordNote(String q) {
            Db.run("insert into note(text) values(?)", q);
        }
    }

    @Test
    void openTelemetryExportsHttpSqlStepAndModelTokenSpansOverOtlpHttp() throws Exception {
        var batches = new CopyOnWriteArrayList<String>();
        var otlpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        otlpServer.createContext("/v1/traces", ex -> {
            batches.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        otlpServer.start();

        var db = Server.make("create table note(text text not null)")
                .otlp(URI.create("http://127.0.0.1:" + otlpServer.getAddress().getPort()));
        try {
            try (var blade = db.run(new TraceApp(), Model.of(Model.says("otel answer")))) {
                var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
                assertEquals("[]", admin.get("/api/traceApp/notes").body());
                until(() -> admin.post("/api/traceApp/askAgent", "{\"q\":\"hello otel\"}", "k-otel-1").status() == 200);
            }
            // blade.close() flushes Telemetry synchronously before returning
            assertFalse(batches.isEmpty(), "Expected OTLP /v1/traces batches");

            var spans = new ArrayList<Map<String, Object>>();
            for (String body : batches) {
                var root = TestSupport.Json.asObject(TestSupport.Json.parse(body));
                for (var rsObj : TestSupport.Json.asArray(root.get("resourceSpans"))) {
                    var rs = TestSupport.Json.asObject(rsObj);
                    for (var ssObj : TestSupport.Json.asArray(rs.get("scopeSpans"))) {
                        var ss = TestSupport.Json.asObject(ssObj);
                        for (var spObj : TestSupport.Json.asArray(ss.get("spans"))) {
                            spans.add(TestSupport.Json.asObject(spObj));
                        }
                    }
                }
            }

            boolean hasHttp = false;
            boolean hasSql = false;
            boolean hasStep = false;
            boolean hasModel = false;
            for (var sp : spans) {
                var attrs = attrsMap(sp);
                if ("GET".equals(attrs.get("http.request.method")) && "/api/traceApp/notes".equals(attrs.get("url.path"))) {
                    hasHttp = true;
                }
                if ("postgresql".equals(attrs.get("db.system")) && String.valueOf(attrs.get("db.statement")).contains("select text from note")) {
                    hasSql = true;
                }
                if ("traceApp.askAgent".equals(attrs.get("blade.job.action")) && "recordNote".equals(attrs.get("blade.step.name"))) {
                    hasStep = true;
                }
                if ("test-model".equals(attrs.get("gen_ai.request.model"))
                        && attrs.containsKey("gen_ai.usage.input_tokens")
                        && attrs.containsKey("gen_ai.usage.output_tokens")) {
                    hasModel = true;
                }
            }
            assertTrue(hasHttp, "Missing HTTP span in " + spans);
            assertTrue(hasSql, "Missing SQL span in " + spans);
            assertTrue(hasStep, "Missing job step span in " + spans);
            assertTrue(hasModel, "Missing model token span in " + spans);
        } finally {
            db.drop();
            otlpServer.stop(0);
        }
    }

    private final CountDownLatch slowEntered = new CountDownLatch(1);
    private final CountDownLatch allowSlow = new CountDownLatch(1);
    private final CountDownLatch stepOneEntered = new CountDownLatch(1);
    private final CountDownLatch allowStepOne = new CountDownLatch(1);
    private final List<String> stopEvents = new CopyOnWriteArrayList<>();

    class StoppingApp {
        private final String tag;

        StoppingApp(String tag) {
            this.tag = tag;
        }

        @Read(EVERYONE)
        String ping() {
            return "pong";
        }

        @Read(EVERYONE)
        String slowRead() throws InterruptedException {
            if ("A".equals(tag)) {
                slowEntered.countDown();
                allowSlow.await(10, TimeUnit.SECONDS);
            }
            return "slow-ok";
        }

        @Write(ADMIN)
        String work(Job job) {
            job.retry(this::first);
            return job.save(this::second);
        }

        void first() throws InterruptedException {
            stopEvents.add("first:" + tag);
            if ("A".equals(tag)) {
                stepOneEntered.countDown();
                allowStepOne.await(10, TimeUnit.SECONDS);
            }
        }

        String second() {
            stopEvents.add("second:" + tag);
            return "done:" + tag;
        }
    }

    @Test
    void gracefulShutdownRejectsNewRequestsWith503FinishesInFlightAndHandsJobsOverAtOnce() throws Exception {
        var db = Server.make();
        var appA = new StoppingApp("A");
        var appB = new StoppingApp("B");

        try (var serverB = db.run(appB)) {
            var serverA = db.run(appA);
            var adminA = new Client(serverA.port(), Server.admin(serverA.port()).orElseThrow());

            // Start a job on A and wait for step 1 to enter
            assertEquals(202, adminA.post("/api/stoppingApp/work", "{}", "handover-1").status());
            assertTrue(stepOneEntered.await(5, TimeUnit.SECONDS));

            // Start an in-flight slow HTTP request on A
            var inFlightSlow = CompletableFuture.supplyAsync(() -> {
                try {
                    return TestSupport.get(serverA.port(), "/api/stoppingApp/slowRead");
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            assertTrue(slowEntered.await(5, TimeUnit.SECONDS));

            // Begin graceful shutdown on A while slowRead is still in flight
            long closeStart = System.nanoTime();
            var closingA = CompletableFuture.runAsync(serverA::close);

            // Immediately after entering stopping, new requests to A must get 503
            until(() -> {
                try {
                    return TestSupport.get(serverA.port(), "/api/stoppingApp/ping").status == 503;
                } catch (Exception e) {
                    return false;
                }
            });
            assertEquals(503, TestSupport.get(serverA.port(), "/health").status);

            // Release stepOne on A (while slowRead is STILL blocked in flight!);
            // A must immediately release its job claim + heartbeat so B takes over well under 20s!
            allowStepOne.countDown();
            until(() -> stopEvents.contains("second:B"));
            long takeoverMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - closeStart);
            assertTrue(takeoverMs < 10_000, "Expected takeover far faster than 20s heartbeat timeout, took " + takeoverMs + "ms");

            // Now let the in-flight slowRead finish -> must return 200 "slow-ok"
            allowSlow.countDown();
            var slowReply = inFlightSlow.get(5, TimeUnit.SECONDS);
            assertEquals(200, slowReply.status);
            assertEquals("\"slow-ok\"", slowReply.body());

            closingA.get(5, TimeUnit.SECONDS);
            assertFalse(stopEvents.contains("second:A"), "Stopping server A must not run step 2 after close");
        } finally {
            allowSlow.countDown();
            allowStepOne.countDown();
            db.drop();
        }
    }

    public static class SigtermApp {
        @Read(EVERYONE)
        public String slow() throws InterruptedException {
            Thread.sleep(600);
            return "sigterm-in-flight-ok";
        }
    }

    @Test
    void sigtermShutdownHookInBladeMainStopsCleanlyAfterDrainingRequests(@TempDir Path tempDir) throws Exception {
        var db = Server.make();
        try {
            // Build an isolated classpath with only blade classes, dependencies, and SigtermApp so Blade.main discovers only SigtermApp
            Path classesDir = tempDir.resolve("app-classes");
            Path pkgDir = classesDir.resolve("dev/bladejava/test");
            Files.createDirectories(pkgDir);
            String appClass = "ObservabilityAndStoppingTest$SigtermApp.class";
            Path testClassesRoot = Path.of(ObservabilityAndStoppingTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Files.copy(testClassesRoot.resolve("dev/bladejava/test/" + appClass), pkgDir.resolve(appClass));

            String testClassesStr = testClassesRoot.toString();
            var cpParts = new ArrayList<String>();
            cpParts.add(classesDir.toString());
            for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
                if (!Path.of(entry).toString().equals(testClassesStr)) {
                    cpParts.add(entry);
                }
            }

            String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            var pb = new ProcessBuilder(javaBin, "-cp", String.join(File.pathSeparator, cpParts), "dev.bladejava.Blade");
            pb.directory(tempDir.toFile());
            pb.environment().put("DATABASE_URL", db.url());
            pb.environment().put("PORT", "0");
            Path childLogFile = tempDir.resolve("child.log");
            pb.redirectOutput(childLogFile.toFile());
            pb.redirectErrorStream(true);
            var proc = pb.start();
            try {
                String firstLine = null;
                long startDeadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
                while (System.nanoTime() < startDeadline) {
                    if (Files.exists(childLogFile)) {
                        var lines = Files.readAllLines(childLogFile, StandardCharsets.UTF_8);
                        var found = lines.stream().filter(l -> l.startsWith("http://127.0.0.1:")).findFirst();
                        if (found.isPresent()) {
                            firstLine = found.get();
                            break;
                        }
                    }
                    assertTrue(proc.isAlive(), "Blade.main exited early: " + (Files.exists(childLogFile) ? Files.readString(childLogFile) : ""));
                    Thread.sleep(20);
                }
                assertNotNull(firstLine, "Blade.main did not print URL");
                int port = Integer.parseInt(firstLine.substring("http://127.0.0.1:".length()).trim());

                TestSupport.get(port, "/health"); // the first request of a new JVM can take longer than the sleep below
                // Send an in-flight slow request, then send SIGTERM (Process.destroy)
                var slowFuture = CompletableFuture.supplyAsync(() -> {
                    try {
                        return TestSupport.get(port, "/api/sigtermApp/slow");
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
                Thread.sleep(150);
                proc.destroy(); // sends SIGTERM on Linux -> triggers Blade shutdown hook
                until(() -> {
                    try {
                        return TestSupport.get(port, "/health").status == 503;
                    } catch (Exception e) {
                        return false;
                    }
                });

                var slowReply = slowFuture.get(10, TimeUnit.SECONDS);
                assertEquals(200, slowReply.status);
                assertEquals("\"sigterm-in-flight-ok\"", slowReply.body());
                assertTrue(proc.waitFor(10, TimeUnit.SECONDS), "Blade.main did not exit after SIGTERM");
                int code = proc.exitValue();
                assertTrue(code == 0 || code == 143, "Unexpected exit code after SIGTERM: " + code);
                String childLog = Files.readString(childLogFile, StandardCharsets.UTF_8);
                assertTrue(childLog.contains("request GET /api/sigtermApp/slow 200") && childLog.contains("request GET /health 503"),
                        "exit=" + code + " out=" + childLog);
            } finally {
                if (proc.isAlive()) proc.destroyForcibly();
            }
        } finally {
            db.drop();
        }
    }

    private static Map<String, Object> attrsMap(Map<String, Object> span) {
        var out = new java.util.LinkedHashMap<String, Object>();
        if (span.get("attributes") instanceof List<?> list) {
            for (var item : list) {
                var entry = TestSupport.Json.asObject(item);
                String k = TestSupport.Json.asString(entry.get("key"));
                var val = TestSupport.Json.asObject(entry.get("value"));
                if (val.containsKey("stringValue")) out.put(k, val.get("stringValue"));
                else if (val.containsKey("intValue")) out.put(k, val.get("intValue"));
            }
        }
        return out;
    }

    private static TestSupport.RawResponse rawPost(int port, String cookie, String path, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var sb = new StringBuilder("POST ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null) sb.append("Cookie: ").append(cookie).append("\r\nSec-Fetch-Site: same-origin\r\n");
        sb.append("Content-Type: application/json\r\nContent-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        byte[] head = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return TestSupport.rawExchange(port, all);
    }

    private static TestSupport.RawResponse rawGet(int port, String cookie, String path) throws Exception {
        var sb = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null) sb.append("Cookie: ").append(cookie).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    private static void until(BooleanSupplier condition) throws InterruptedException {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(15); !condition.getAsBoolean(); Thread.sleep(15)) {
            assertTrue(System.nanoTime() < end, "Condition did not become true within 15 seconds");
        }
    }
}
