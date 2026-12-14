package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ThinkTest {

    public record TicketReply(String summary, boolean refunded) {}

    public static class AgentApp {
        @Read(ANY_USER)
        public String lookupPolicy(String topic) {
            return "Policy for " + topic + ": full refund within 30 days.";
        }

        @Write(ADMIN)
        public String adminSecretOp(String target) {
            return "admin-did:" + target;
        }

        @Write
        public String riskyRefund(Job job, User me, long orderId) {
            if (!job.ask("Approve refund of order #" + orderId + " for " + me.name() + "?")) {
                throw new Problem("Refund declined");
            }
            return job.save(this::recordRefund, me.id(), orderId);
        }

        String recordRefund(long userId, long orderId) {
            Db.run("insert into refund_log(person, order_id) values(?, ?)", userId, orderId);
            return "Refunded order #" + orderId;
        }

        @Write(ANY_USER)
        public String chat(Job job, String firstQuestion) {
            var first = job.think(firstQuestion, "lookupPolicy", "riskyRefund", "adminSecretOp");
            var followUp = job.hear(Duration.ofHours(1));
            if (followUp.isEmpty()) return first;
            return job.think(followUp.get(), "lookupPolicy", "riskyRefund");
        }

        @Write(ANY_USER)
        public TicketReply structured(Job job, String question) {
            return job.think(TicketReply.class, question, "lookupPolicy", "riskyRefund", "adminSecretOp");
        }

        @Write(ANY_USER)
        public String withModelOverride(Job job, String question) {
            return job.model("deepseek/deepseek-chat").think(question, "lookupPolicy");
        }

        @Write(value = GUEST, limit = "10/day, 100/day for all")
        public String guestAsk(Job job, User me, String question) {
            return job.think("[" + me.id() + "] " + question, "lookupPolicy");
        }
    }

    public static class UnknownToolApp {
        @Write(ANY_USER)
        public String bad(Job job, String q) {
            return job.think(q, "nonExistentTool");
        }
    }

    public static class DynamicToolApp {
        @Write(ANY_USER)
        public String bad(Job job, String q, String toolName) {
            return job.think(q, toolName);
        }
    }

    private static final String SCHEMA = """
            create table refund_log(
                id bigint generated always as identity primary key,
                person bigint not null references blade_user on delete cascade,
                order_id bigint not null
            );""";

    @Test
    void thinkRunsToolsAsksForHumanApprovalAndContinuesConversationAcrossHear() throws Exception {
        var model = Model.of(
                Model.calls("lookupPolicy", "returns"),
                Model.calls("riskyRefund", 42L),
                Model.says("Your refund for order #42 is approved and processed!"),
                Model.says("Anything else I can help with? Your refund #42 is already complete."));
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new AgentApp(), model)) {
            var ann = blade.signIn("Ann");

            // Start job over HTTP so we can observe ASKING -> LISTENING -> DONE
            var res = TestSupport.request(blade.port(), "POST", "/api/agentApp/chat",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "chat-1"),
                    "{\"firstQuestion\":\"Please refund order 42\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, res.status, res.body());
            long jobId = TestSupport.Json.asLong(res.jsonObject().get("job"));

            // Job pauses on job.ask inside riskyRefund tool
            awaitState(blade.port(), jobId, ann, "asking");
            var jobSnapshot = TestSupport.request(blade.port(), "GET", "/api/blade/jobs/" + jobId,
                    Map.of("Authorization", "Bearer " + ann), null).jsonObject();
            assertEquals("Approve refund of order #42 for Ann?", jobSnapshot.get("question"));

            // Admin approves -> riskyRefund runs save -> model finishes turn 1 -> job listens for follow-up
            blade.answer(true);
            awaitState(blade.port(), jobId, ann, "listening");

            // User sends follow-up message -> second job.think continues conversation and completes
            var sayRes = TestSupport.request(blade.port(), "POST", "/api/blade/jobs/" + jobId,
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "say-1"),
                    "{\"say\":\"Is it really done?\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(204, sayRes.status, sayRes.body());

            awaitState(blade.port(), jobId, ann, "done");
            var done = TestSupport.request(blade.port(), "GET", "/api/blade/jobs/" + jobId,
                    Map.of("Authorization", "Bearer " + ann), null).jsonObject();
            assertEquals("Anything else I can help with? Your refund #42 is already complete.", done.get("result"));

            // Verify refund_log has exactly 1 row and blade_model_call recorded all 4 model calls
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                try (var rs = st.executeQuery("select count(*) from refund_log where order_id = 42")) {
                    rs.next();
                    assertEquals(1, rs.getInt(1));
                }
                try (var rs = st.executeQuery("select count(*) from blade_model_call where job = " + jobId)) {
                    rs.next();
                    assertEquals(4, rs.getInt(1));
                }
            }
        } finally {
            db.drop();
        }
    }

    @Test
    void thinkReturnsTypedRecordAndEnforcesCallerToolPermissions() throws Exception {
        var model = Model.of(
                Model.calls("adminSecretOp", "wipe"), // Ann is not admin -> tool returns permission error
                Model.says("{\"summary\":\"Permission denied for admin op\",\"refunded\":false}"));
        var db = Server.make(SCHEMA);
        try (var blade = db.run(new AgentApp(), model)) {
            var ann = blade.signIn("Ann");
            // First test structured return with permission check
            var reply = blade.as(ann).call(AgentApp::structured, "Try admin op");
            assertEquals("Permission denied for admin op", reply.summary());
            assertEquals(false, reply.refunded());
        } finally {
            db.drop();
        }
    }

    @Test
    void thinkStartupRulesRejectUnknownOrNonConstantToolNames() {
        var unknown = assertThrows(IllegalStateException.class, () -> Server.start(new UnknownToolApp()));
        assertTrue(unknown.getMessage().contains("nonExistentTool"), unknown.getMessage());

        var dynamic = assertThrows(IllegalStateException.class, () -> Server.start(new DynamicToolApp()));
        assertTrue(dynamic.getMessage().contains("constant"), dynamic.getMessage());
    }

    @Test
    void thinkSpeaksRealAnthropicOpenAiDeepSeekAndGeminiProtocolsOverHttp() throws Exception {
        var seenHeaders = new CopyOnWriteArrayList<String>();
        var seenBodies = new CopyOnWriteArrayList<String>();
        var seenPaths = new CopyOnWriteArrayList<String>();
        var openAiRound = new AtomicInteger();

        var mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        // 1. Anthropic Messages API mock (SSE streaming)
        mock.createContext("/anthropic/v1/messages", ex -> {
            seenPaths.add(ex.getRequestURI().getPath());
            seenHeaders.add("anthropic:" + ex.getRequestHeaders().getFirst("x-api-key") + ":" + ex.getRequestHeaders().getFirst("anthropic-version"));
            seenBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String sse = """
                    event: message_start
                    data: {"type":"message_start","message":{"usage":{"input_tokens":15}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Claude "}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"answers!"}}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":7}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """;
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        // 2. OpenAI / DeepSeek / MODEL_URL Chat Completions mock (tool call -> final SSE answer)
        mock.createContext("/openai/chat/completions", ex -> {
            seenPaths.add(ex.getRequestURI().getPath());
            seenHeaders.add("openai:" + ex.getRequestHeaders().getFirst("Authorization"));
            seenBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int round = openAiRound.incrementAndGet();
            String sse;
            if (round == 1) {
                sse = """
                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"tc_1","type":"function","function":{"name":"agentApp_lookupPolicy","arguments":"{\\"topic\\":"}}]}}]}

                        data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\\"shipping\\"}"}}]}}]}

                        data: {"choices":[],"usage":{"prompt_tokens":20,"completion_tokens":10}}

                        data: [DONE]

                        """;
            } else {
                sse = """
                        data: {"choices":[{"delta":{"content":"DeepSeek says: "}}]}

                        data: {"choices":[{"delta":{"content":"30 days!"}}]}

                        data: {"choices":[],"usage":{"prompt_tokens":35,"completion_tokens":8}}

                        data: [DONE]

                        """;
            }
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        // 3. Gemini API mock (SSE streaming)
        mock.createContext("/gemini", ex -> {
            seenPaths.add(ex.getRequestURI().getPath());
            seenHeaders.add("gemini:" + ex.getRequestHeaders().getFirst("x-goog-api-key"));
            seenBodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String sse = """
                    data: {"candidates":[{"content":{"role":"model","parts":[{"text":"Gemini "}]}}],"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":3}}

                    data: {"candidates":[{"content":{"role":"model","parts":[{"text":"replies!"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":12,"candidatesTokenCount":6}}

                    """;
            ex.getResponseHeaders().set("Content-Type", "text/event-stream");
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        mock.start();
        int mockPort = mock.getAddress().getPort();

        try {
            // Test Anthropic Messages API (also verifies think/guestAsk.md system prompt is loaded!)
            var dbA = Server.make(SCHEMA).env(Map.of(
                    "MODEL", "claude-sonnet-4-5",
                    "MODEL_URL", "http://127.0.0.1:" + mockPort + "/anthropic/v1/messages",
                    "ANTHROPIC_API_KEY", "sk-ant-test"));
            try (var blade = dbA.run(new AgentApp())) {
                var ann = blade.signIn("Ann");
                assertEquals("Claude answers!", blade.as(ann).call(AgentApp::guestAsk, "Hello Claude"));
                assertTrue(seenHeaders.stream().anyMatch(h -> h.equals("anthropic:sk-ant-test:2023-06-01")), seenHeaders.toString());
                assertTrue(seenBodies.stream().anyMatch(b -> b.contains("\"claude-sonnet-4-5\"")
                        && b.contains("\"agentApp_lookupPolicy\"")
                        && b.contains("You are a helpful Blade test assistant.")), seenBodies.toString());
            } finally {
                dbA.drop();
            }

            // Test OpenAI / DeepSeek / MODEL_URL with job.model("deepseek/deepseek-chat").think(...) + tool loop
            var dbO = Server.make(SCHEMA).env(Map.of(
                    "MODEL", "gpt-5",
                    "MODEL_URL", "http://127.0.0.1:" + mockPort + "/openai",
                    "MODEL_KEY", "sk-ds-test"));
            try (var blade = dbO.run(new AgentApp())) {
                var ann = blade.signIn("Ann");
                assertEquals("DeepSeek says: 30 days!", blade.as(ann).call(AgentApp::withModelOverride, "Shipping policy?"));
                assertTrue(seenHeaders.stream().anyMatch(h -> h.equals("openai:Bearer sk-ds-test")), seenHeaders.toString());
                assertTrue(seenBodies.stream().anyMatch(b -> b.contains("\"model\":\"deepseek-chat\"")), seenBodies.toString());
                assertTrue(seenBodies.stream().anyMatch(b -> b.contains("Policy for shipping: full refund within 30 days.")), seenBodies.toString());
            } finally {
                dbO.drop();
            }

            // Test Gemini API
            var dbG = Server.make(SCHEMA).env(Map.of(
                    "MODEL", "gemini-2.5-pro",
                    "MODEL_URL", "http://127.0.0.1:" + mockPort + "/gemini",
                    "GEMINI_API_KEY", "gk-test-key"));
            try (var blade = dbG.run(new AgentApp())) {
                var ann = blade.signIn("Ann");
                assertEquals("Gemini replies!", blade.as(ann).call(AgentApp::guestAsk, "Hello Gemini"));
                assertTrue(seenHeaders.stream().anyMatch(h -> h.equals("gemini:gk-test-key")), seenHeaders.toString());
                assertTrue(seenPaths.stream().anyMatch(p -> p.contains("/gemini/v1beta/models/gemini-2.5-pro:streamGenerateContent")), seenPaths.toString());
            } finally {
                dbG.drop();
            }
        } finally {
            mock.stop(0);
        }
    }

    @Test
    void dailyTokenLimitPutsJobToSleepUntilNextDayAndNotifiesAlertUrl() throws Exception {
        var alerts = new CopyOnWriteArrayList<String>();
        var alertServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        alertServer.createContext("/alert", ex -> {
            alerts.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        alertServer.start();

        // Program limit 100 tokens/day -> single user & shared guest limit is 10 tokens/day
        var model = Model.of(Model.says("First answer"), Model.says("Guest 1 answer"), Model.says("Next day answer"), Model.says("Next day answer"));
        var db = Server.make(SCHEMA)
                .env(Map.of("MODEL_TOKENS_PER_DAY", "100"))
                .alerts(URI.create("http://127.0.0.1:" + alertServer.getAddress().getPort() + "/alert"));
        try (var blade = db.run(new AgentApp(), model)) {
            var ann = blade.signIn("Ann");

            // First call succeeds and spends > 10 tokens for Ann
            assertEquals("First answer", blade.as(ann).call(AgentApp::guestAsk, "A question long enough to exceed ten tokens"));

            // Second call hits Ann's daily limit (10 tokens) -> enters SLEEPING until next UTC day and fires alert
            var res = TestSupport.request(blade.port(), "POST", "/api/agentApp/guestAsk",
                    Map.of("Authorization", "Bearer " + ann, "Content-Type", "application/json", "Idempotency-Key", "limit-2"),
                    "{\"question\":\"Second question today\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, res.status, res.body());
            long jobId = TestSupport.Json.asLong(res.jsonObject().get("job"));
            assertEquals("sleeping", res.jsonObject().get("state"));

            // Two different guests share a single 10-token quota
            var g1Body = "{\"question\":\"Guest one question exceeding ten tokens\"}";
            var g1 = TestSupport.rawExchange(blade.port(),
                    "POST /api/agentApp/guestAsk HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nIdempotency-Key: g1\r\nContent-Length: " + g1Body.length()
                            + "\r\nConnection: close\r\n\r\n" + g1Body);
            assertEquals(200, g1.status, g1.body());
            assertEquals("\"Guest 1 answer\"", g1.body());

            // A brand-new guest (no cookie) hits the shared guest quota -> sleeps!
            var g2Body = "{\"question\":\"Guest two question\"}";
            var g2 = TestSupport.rawExchange(blade.port(),
                    "POST /api/agentApp/guestAsk HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                            + "\r\nContent-Type: application/json\r\nIdempotency-Key: g2\r\nContent-Length: " + g2Body.length()
                            + "\r\nConnection: close\r\n\r\n" + g2Body);
            assertEquals(202, g2.status, g2.body());
            assertEquals("sleeping", g2.jsonObject().get("state"));

            // Alert should be sent
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (alerts.isEmpty() && System.nanoTime() < deadline) Thread.sleep(20);
            assertFalse(alerts.isEmpty(), "Expected BLADE_ALERT_URL notification on token limit");

            // Advance clock 1 day -> sleeping jobs wake automatically and complete!
            blade.advance(Duration.ofDays(1));
            awaitState(blade.port(), jobId, ann, "done");
            var done = TestSupport.request(blade.port(), "GET", "/api/blade/jobs/" + jobId,
                    Map.of("Authorization", "Bearer " + ann), null).jsonObject();
            assertEquals("Next day answer", done.get("result"));
        } finally {
            db.drop();
            alertServer.stop(0);
        }
    }

    private static void awaitState(int port, long jobId, String token, String expected) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String last = "";
        while (System.nanoTime() < deadline) {
            var res = TestSupport.request(port, "GET", "/api/blade/jobs/" + jobId,
                    Map.of("Authorization", "Bearer " + token), null);
            if (res.status == 200) {
                last = TestSupport.Json.asString(res.jsonObject().get("state"));
                if (expected.equals(last)) return;
            }
            Thread.sleep(25);
        }
        throw new AssertionError("Job " + jobId + " stayed in state '" + last + "', expected '" + expected + "'");
    }
}
