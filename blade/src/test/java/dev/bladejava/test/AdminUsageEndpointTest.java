package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AdminUsageEndpointTest {

    static class App {
        @Read(EVERYONE)
        String ping() {
            return "ok";
        }
    }

    private static TestSupport.RawResponse post(int port, String path, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var head = ("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port
                + "\r\nContent-Type: application/json\r\nContent-Length: " + body.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return TestSupport.rawExchange(port, all);
    }

    private static TestSupport.RawResponse get(int port, String cookie, String path) throws Exception {
        var sb = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null) sb.append("Cookie: ").append(cookie).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    @Test
    void adminUsageEndpointReturnsTodayAndDailySummariesAndEnforcesInPersonAdminAccess() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            var adminRes = post(blade.port(), "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin@usage.test\",\"password\":\"admin-pass-12345\"}");
            assertEquals(200, adminRes.status, adminRes.body());
            var adminCookie = adminRes.header("set-cookie").split(";", 2)[0];
            var adminBearer = TestSupport.Json.asString(adminRes.jsonObject().get("token"));
            long adminId = TestSupport.Json.asLong(adminRes.jsonObject().get("id"));

            var userRes = post(blade.port(), "/api/blade/signup",
                    "{\"name\":\"Alice\",\"email\":\"alice@usage.test\",\"password\":\"alice-pass-12345\"}");
            assertEquals(200, userRes.status, userRes.body());
            var userCookie = userRes.header("set-cookie").split(";", 2)[0];
            long aliceId = TestSupport.Json.asLong(userRes.jsonObject().get("id"));

            // Access control: anonymous 401, non-admin 403, admin bearer token 403 (@InPerson admin)
            assertEquals(401, get(blade.port(), null, "/api/blade/admin/usage").status);
            assertEquals(403, get(blade.port(), userCookie, "/api/blade/admin/usage").status);
            var bearer = TestSupport.rawExchange(blade.port(), "GET /api/blade/admin/usage HTTP/1.1\r\nHost: 127.0.0.1:"
                    + blade.port() + "\r\nAuthorization: Bearer " + adminBearer + "\r\nConnection: close\r\n\r\n");
            assertEquals(403, bearer.status);

            // Seed model calls: recent (both today & 24h) + >30h ago (excluded from both)
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement()) {
                st.execute("""
                        insert into blade_model_call(job, step_position, person, guest, model, input_tokens, output_tokens, duration_ms, created_at)
                        values
                          (1, 0, %d, false, 'claude-sonnet-4-5', 700, 300, 1100, now() - interval '1 minute'),
                          (2, 0, %d, false, 'deepseek/deepseek-chat', 400, 100, 500, now() - interval '30 seconds'),
                          (3, 0, %d, false, 'claude-sonnet-4-5', 99999, 99999, 99999, now() - interval '36 hours')
                        """.formatted(aliceId, adminId, aliceId));
            }

            var res = get(blade.port(), adminCookie, "/api/blade/admin/usage");
            assertEquals(200, res.status, res.body());
            var root = res.jsonObject();
            var today = TestSupport.Json.asObject(root.get("today"));
            var daily = TestSupport.Json.asObject(root.get("daily"));

            assertEquals(2L, TestSupport.Json.asLong(today.get("totalCalls")));
            assertEquals(1100L, TestSupport.Json.asLong(today.get("totalInputTokens")));
            assertEquals(400L, TestSupport.Json.asLong(today.get("totalOutputTokens")));
            assertEquals(1600L, TestSupport.Json.asLong(today.get("totalDurationMs")));
            assertEquals(2L, TestSupport.Json.asLong(today.get("uniqueUsers")));

            assertEquals(2L, TestSupport.Json.asLong(daily.get("totalCalls")));
            var byModel = TestSupport.Json.asArray(daily.get("byModel"));
            assertEquals(2, byModel.size());
            var firstModel = TestSupport.Json.asObject(byModel.getFirst());
            assertEquals("claude-sonnet-4-5", TestSupport.Json.asString(firstModel.get("model")));
            assertEquals(1L, TestSupport.Json.asLong(firstModel.get("calls")));
            assertEquals(700L, TestSupport.Json.asLong(firstModel.get("inputTokens")));
            assertEquals(300L, TestSupport.Json.asLong(firstModel.get("outputTokens")));
            assertEquals(1100L, TestSupport.Json.asLong(firstModel.get("totalDurationMs")));
            assertEquals(1L, TestSupport.Json.asLong(firstModel.get("uniqueUsers")));

            var topUsers = TestSupport.Json.asArray(daily.get("topUsers"));
            assertEquals(2, topUsers.size());
            var top1 = TestSupport.Json.asObject(topUsers.getFirst());
            assertEquals("Alice", TestSupport.Json.asString(top1.get("name")));
            assertEquals("alice@usage.test", TestSupport.Json.asString(top1.get("email")));

            // /blade HTML includes AI Usage tab and remains 100% self-contained
            var html = get(blade.port(), adminCookie, "/blade").body();
            assertTrue(html.contains("data-tab=\"usage\""));
            assertTrue(html.contains("AI Usage"));
            assertTrue(html.contains("/api/blade/admin/usage"));
            assertFalse(html.contains("https://") || html.contains("http://"));
        } finally {
            db.drop();
        }
    }
}
