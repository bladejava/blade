package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.Pure;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ANY_USER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobEventsTest {

    record SseEvent(String type, String data) {}

    private static final java.util.concurrent.ConcurrentHashMap<String, CountDownLatch> GATES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentHashMap<String, AtomicInteger> COUNTS = new java.util.concurrent.ConcurrentHashMap<>();

    public static class StreamApp {
        final String key;

        StreamApp(String key) {
            this.key = key;
        }

        @Write(ANY_USER)
        public String streamWork(Job job, String topic) {
            var prep = job.save(this::prepare, topic);
            return job.retry(this::generate, prep);
        }

        @Write(ANY_USER)
        public String flakyStream(Job job) {
            return job.retry(this::flakyGenerate);
        }

        @Write(at = "0 0 1 1 *")
        public void nightlyJob(Job job) {
            job.ask("Continue nightly?");
        }

        @Write(ANY_USER)
        public String waitApproval(Job job) {
            return job.ask("Wait for many?") ? "approved" : "denied";
        }

        String prepare(String topic) {
            return "prepared:" + topic;
        }

        String generate(String prep) {
            waitForGate(key);
            Job.show("Hello ");
            Job.show(prep);
            return "done:" + prep;
        }

        String flakyGenerate() {
            waitForGate(key);
            int n = incrementAttempt(key);
            if (n == 1) {
                Job.show("partial-bad-text");
                throw new RuntimeException("transient network drop");
            }
            Job.show("clean-final-text");
            return "recovered";
        }

        @Pure
        static void waitForGate(String key) {
            var latch = GATES.get(key);
            if (latch != null) awaitLatch(latch);
        }

        @Pure
        static int incrementAttempt(String key) {
            return COUNTS.computeIfAbsent(key, _ -> new AtomicInteger()).incrementAndGet();
        }
    }

    public static class ShowInJobBodyApp {
        @Write(ANY_USER)
        public void bad(Job job) {
            Job.show("nope");
        }
    }

    @Test
    void sseStreamsStepsLiveShowTextAndTerminalStateThenCloses() throws Exception {
        var proceed = new CountDownLatch(1);
        GATES.put("live", proceed);
        var app = new StreamApp("live");
        var db = Server.make();
        try (var blade = db.run(app)) {
            var ann = blade.signIn("Ann");

            // Start job asynchronously (blocks inside generate until proceed latch opens)
            var startRes = TestSupport.request(blade.port(), "POST", "/api/streamApp/streamWork",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "stream-1"),
                    "{\"topic\":\"blade\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, startRes.status, startRes.body());
            long jobId = TestSupport.Json.asLong(startRes.jsonObject().get("job"));

            // Connect SSE client while job is working, then release the latch
            var events = readSseStream(blade.port(), jobId, ann, proceed::countDown);

            // Must have step events (save + retry), show events, and terminal state=done
            assertTrue(events.stream().anyMatch(e -> e.type.equals("step") && e.data.contains("\"kind\":\"save\"") && e.data.contains("\"index\":0")), events.toString());
            var shown = events.stream().filter(e -> e.type.equals("show")).map(SseEvent::data).reduce("", String::concat);
            assertEquals("Hello prepared:blade", shown, events.toString());
            var lastState = events.stream().filter(e -> e.type.equals("state")).reduce((_, b) -> b).orElseThrow();
            var stateObj = TestSupport.Json.asObject(TestSupport.Json.parse(lastState.data));
            assertEquals("done", stateObj.get("state"));
            assertEquals("done:prepared:blade", stateObj.get("result"));

            // Reconnecting after completion replays recorded steps (NOT old show text) and closes at terminal state
            var replayed = readSseStream(blade.port(), jobId, ann, () -> {});
            assertTrue(replayed.stream().anyMatch(e -> e.type.equals("step") && e.data.contains("\"name\":\"prepare\"")), replayed.toString());
            assertTrue(replayed.stream().anyMatch(e -> e.type.equals("step") && e.data.contains("\"name\":\"generate\"")), replayed.toString());
            assertFalse(replayed.stream().anyMatch(e -> e.type.equals("show")), "Old show text must NOT be replayed: " + replayed);
            assertTrue(replayed.stream().anyMatch(e -> e.type.equals("state") && e.data.contains("\"state\":\"done\"")), replayed.toString());
        } finally {
            db.drop();
        }
    }

    @Test
    void sseEmitsRetryEventWhenARetryAttemptFailsSoClientClearsPartialShowText() throws Exception {
        var proceed = new CountDownLatch(1);
        GATES.put("flaky", proceed);
        COUNTS.remove("flaky");
        var app = new StreamApp("flaky");
        var db = Server.make();
        try (var blade = db.run(app)) {
            var ann = blade.signIn("Ann");
            var startRes = TestSupport.request(blade.port(), "POST", "/api/streamApp/flakyStream",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "flaky-1"),
                    "{}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, startRes.status, startRes.body());
            long jobId = TestSupport.Json.asLong(startRes.jsonObject().get("job"));

            var events = readSseStream(blade.port(), jobId, ann, proceed::countDown);

            // Simulate client-side shown buffer: append on "show", clear on "retry"
            var buffer = new StringBuilder();
            boolean sawRetry = false;
            for (var e : events) {
                if (e.type.equals("show")) buffer.append(e.data);
                if (e.type.equals("retry")) { sawRetry = true; buffer.setLength(0); }
            }
            assertTrue(sawRetry, "Expected retry event in " + events);
            assertEquals("clean-final-text", buffer.toString(), "Partial text before retry must be cleared: " + events);
            assertTrue(events.stream().anyMatch(e -> e.type.equals("state") && e.data.contains("\"result\":\"recovered\"")), events.toString());
        } finally {
            db.drop();
        }
    }

    @Test
    void sseEnforcesPermissionsMatchingJobEndpoint() throws Exception {
        var proceed = new CountDownLatch(1);
        GATES.put("perm", proceed);
        var app = new StreamApp("perm");
        var db = Server.make();
        try (var blade = db.run(app)) {
            var admin = Server.admin(blade.port()).orElseThrow();
            var ann = blade.signIn("Ann");
            var bob = blade.signIn("Bob");

            var startRes = TestSupport.request(blade.port(), "POST", "/api/streamApp/streamWork",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "perm-1"),
                    "{\"topic\":\"private\"}".getBytes(StandardCharsets.UTF_8));
            long jobId = TestSupport.Json.asLong(startRes.jsonObject().get("job"));

            // Unauthenticated -> 401
            var noAuth = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/jobs/" + jobId + "/events HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n");
            assertEquals(401, noAuth.status);

            // Another user (Bob) -> 404 (same as GET /api/blade/jobs/{id})
            var bobRes = TestSupport.request(blade.port(), "GET", "/api/blade/jobs/" + jobId + "/events",
                    Map.of("Authorization", "Bearer " + bob), null);
            assertEquals(404, bobRes.status);

            // Admin can see Ann's job events
            proceed.countDown();
            var adminEvents = readSseStream(blade.port(), jobId, admin, () -> {});
            assertTrue(adminEvents.stream().anyMatch(e -> e.type.equals("state") && e.data.contains("\"state\":\"done\"")));

            // Scheduled (@Write(at = ...)) job: only admin can access events
            var schedRes = TestSupport.request(blade.port(), "POST", "/api/streamApp/nightlyJob",
                    Map.of("Authorization", "Bearer " + admin, "Content-Type", "application/json", "Idempotency-Key", "sched-1"),
                    "{}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, schedRes.status);
            long schedJobId = TestSupport.Json.asLong(schedRes.jsonObject().get("job"));
            var annSched = TestSupport.request(blade.port(), "GET", "/api/blade/jobs/" + schedJobId + "/events",
                    Map.of("Authorization", "Bearer " + ann), null);
            assertEquals(404, annSched.status);
        } finally {
            db.drop();
        }
    }

    @Test
    void jobShowOutsideRetryStopsStartup() {
        var err = assertThrows(IllegalStateException.class, () -> Server.start(new ShowInJobBodyApp()));
        assertTrue(err.getMessage().contains("Job.show"), err.getMessage());
    }

    @Test
    void manyConcurrentSseStreamsDoNotBlockHealthOrHammerDatabase() throws Exception {
        int streamCount = 300; // exceeds the old jdk.httpserver.maxConnections=256 ceiling
        var db = Server.make();
        try (var blade = db.run(new StreamApp("many"))) {
            var ann = blade.signIn("Ann");
            var startRes = TestSupport.request(blade.port(), "POST", "/api/streamApp/waitApproval",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "many-1"),
                    "{}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, startRes.status, startRes.body());
            long jobId = TestSupport.Json.asLong(startRes.jsonObject().get("job"));

            var connected = new CountDownLatch(streamCount);
            var finished = new CountDownLatch(streamCount);
            var doneCount = new AtomicInteger();
            var failures = new java.util.concurrent.ConcurrentLinkedQueue<Throwable>();
            var sockets = new java.util.concurrent.CopyOnWriteArrayList<java.net.Socket>();

            for (int i = 0; i < streamCount; i++) {
                Thread.ofVirtual().start(() -> {
                    try (var socket = new java.net.Socket("127.0.0.1", blade.port())) {
                        sockets.add(socket);
                        socket.setSoTimeout(15_000);
                        var req = "GET /api/blade/jobs/" + jobId + "/events HTTP/1.1\r\n"
                                + "Host: 127.0.0.1:" + blade.port() + "\r\n"
                                + "Authorization: Bearer " + ann + "\r\n\r\n";
                        socket.getOutputStream().write(req.getBytes(StandardCharsets.ISO_8859_1));
                        socket.getOutputStream().flush();
                        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                        String statusLine = reader.readLine();
                        if (statusLine == null || !statusLine.contains(" 200 ")) {
                            throw new AssertionError("Expected 200, got: " + statusLine);
                        }
                        boolean counted = false;
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (!counted && line.contains("\"state\":\"asking\"")) {
                                counted = true;
                                connected.countDown();
                            }
                            if (line.contains("\"state\":\"done\"")) {
                                doneCount.incrementAndGet();
                                break;
                            }
                        }
                    } catch (Throwable t) {
                        failures.add(t);
                    } finally {
                        finished.countDown();
                    }
                });
            }

            try {
                assertTrue(connected.await(10, TimeUnit.SECONDS),
                        "All " + streamCount + " SSE streams must connect (remaining=" + connected.getCount() + ", failures=" + failures.size() + ", first=" + failures.peek() + ")");

                // /health must stay responsive while > 256 SSE streams are open
                var health = TestSupport.rawExchange(blade.port(),
                        "GET /health HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n");
                assertEquals(200, health.status, "GET /health must not be blocked by open SSE streams");

                // Let Postgres flush stats from the 300 initial handshakes before measuring steady-state SSE polling load
                Thread.sleep(1200);
                // Shared poller: 300 open streams for 1 second must stay O(1) (~5-15 tx/s), not ~1,500-3,000 tx/s
                long txBefore = dbXactCount(db.jdbc());
                Thread.sleep(1000);
                long txAfter = dbXactCount(db.jdbc());
                long delta = txAfter - txBefore;
                assertTrue(delta < 100, "Expected shared polling (< 100 tx/s for 300 streams), but saw " + delta + " tx in 1s");

                // Simulate another server finishing the job directly in Postgres (bypasses local in-memory JobEvents.state)
                db.sql("update blade_job set state = 'DONE', result = '\"approved\"', ended_at = now() where id = " + jobId);

                assertTrue(finished.await(10, TimeUnit.SECONDS),
                        "All SSE streams should receive cross-server terminal state (remaining=" + finished.getCount() + ")");
                assertEquals(streamCount, doneCount.get(), "Every stream should see state=done; failures=" + failures);
            } finally {
                for (var s : sockets) {
                    try { s.close(); } catch (Exception ignored) {}
                }
            }
        } finally {
            db.drop();
        }
    }

    private static long dbXactCount(String jdbcUrl) throws Exception {
        try (var conn = java.sql.DriverManager.getConnection(jdbcUrl);
             var st = conn.createStatement();
             var rs = st.executeQuery("select xact_commit + xact_rollback from pg_stat_database where datname = current_database()")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<SseEvent> readSseStream(int port, long jobId, String token, Runnable afterConnected) throws Exception {
        try (var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()) {
            var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/blade/jobs/" + jobId + "/events"))
                    .timeout(Duration.ofSeconds(15))
                    .header("Authorization", "Bearer " + token)
                    .GET().build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
            assertEquals(200, res.statusCode());
            assertTrue(res.headers().firstValue("content-type").orElse("").startsWith("text/event-stream"));
            afterConnected.run();

            var events = new ArrayList<SseEvent>();
            try (var reader = new BufferedReader(new InputStreamReader(res.body(), StandardCharsets.UTF_8))) {
                String eventType = "message";
                var data = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (!data.isEmpty() || !eventType.equals("message")) {
                            events.add(new SseEvent(eventType, data.toString()));
                        }
                        eventType = "message";
                        data.setLength(0);
                    } else if (line.startsWith("event:")) {
                        eventType = line.substring(6).strip();
                    } else if (line.startsWith("data:")) {
                        if (!data.isEmpty()) data.append('\n');
                        String val = line.substring(5);
                        if (val.startsWith(" ")) val = val.substring(1);
                        data.append(val);
                    }
                }
            }
            return events;
        }
    }
}
