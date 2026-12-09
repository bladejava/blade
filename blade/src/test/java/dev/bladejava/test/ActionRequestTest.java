package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Page;
import dev.bladejava.Paging;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies Request injection on normal @Read/@Write actions while preserving strict webhook/CSRF boundaries. */
class ActionRequestTest {

    record Item(long id, String label) {}

    static class SaasApp {
        @Read(EVERYONE)
        String geo(Request req, String tag) {
            return req.ip() + "|" + req.header("CF-IPCountry") + "|" + req.header("User-Agent") + "|" + req.query("tag") + "|" + req.body() + "|" + tag;
        }

        @Read
        Page<Item> myItems(User me, Request req, Paging paging) {
            // Reads ip() alongside User and Paging; user-scoped query ensures stranger replay works cleanly.
            if (req.ip().isEmpty()) throw new Problem("missing ip");
            return Db.page(Item.class, paging, "select id, label from item where owner = ? order by id", me.id());
        }

        @Write
        String createWithTurnstile(User me, Request req, String label) {
            String token = req.header("CF-Turnstile-Response");
            Db.run("insert into item(owner, label) values(?, ?)", me.id(), label);
            return me.name() + ":" + req.ip() + ":" + token + ":" + label;
        }

        @Write(EVERYONE)
        String openSignupForm(Request req, String email) {
            return req.ip() + ":" + req.header("CF-IPCountry") + ":" + email;
        }

        @Write
        String generateJob(Job job, User me, Request req, String prompt) {
            String country = req.header("CF-IPCountry");
            String ip = req.ip();
            if (!job.ask("Allow " + me.name() + " from " + country + " (" + ip + ")?")) return "denied";
            return me.name() + "|" + ip + "|" + country + "|" + prompt;
        }

        @Write(EVERYONE)
        void stripeWebhook(Request req) {
            if (!req.header("Stripe-Signature").equals("ok")) throw new Problem("bad signature");
            Db.run("insert into webhook_log(body) values(?)", req.body());
        }

        @Read(EVERYONE)
        String inspectCaller(Request req, Optional<String> headerName) {
            return headerName.map(req::header).orElse(req.ip());
        }
    }

    private static final String SCHEMA = """
            create table item(id bigint generated always as identity primary key, owner bigint not null, label text not null);
            create table webhook_log(body text not null)""";

    @Test
    void normalActionsReceiveRequestMetadataAndKeepOriginAndAuthBoundaries(@TempDir Path tempDir) throws Exception {
        var db = Server.make(SCHEMA).proxies(1);
        try (var blade = db.startAndDrop(new SaasApp())) {
            var port = blade.port();
            var bobToken = blade.signIn("Bob");

            // 1. @Read(EVERYONE) with Request reads ip (via X-Forwarded-For), headers, query, and empty body.
            var geo = TestSupport.request(port, "GET", "/api/saasApp/geo?tag=hi",
                    Map.of("X-Forwarded-For", "203.0.113.9", "CF-IPCountry", "SG", "User-Agent", "ArtifoxTest/1.0"), null);
            assertEquals(200, geo.status, geo.body());
            assertEquals("\"203.0.113.9|SG|ArtifoxTest/1.0|hi||hi\"", geo.body());

            // 2. @Write(USER) with Request requires authentication, rejects cross-origin, rejects text/plain, accepts valid JSON.
            var unauth = TestSupport.request(port, "POST", "/api/saasApp/createWithTurnstile",
                    Map.of("Authorization", "", "Content-Type", "application/json", "CF-Turnstile-Response", "tok-1"),
                    "{\"label\":\"a\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(401, unauth.status, unauth.body());

            var crossOriginUser = TestSupport.request(port, "POST", "/api/saasApp/createWithTurnstile",
                    Map.of("Authorization", "Bearer " + bobToken, "Origin", "https://evil.example",
                            "Content-Type", "application/json", "CF-Turnstile-Response", "tok-1"),
                    "{\"label\":\"a\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(403, crossOriginUser.status, crossOriginUser.body());

            var crossSiteSecFetch = TestSupport.request(port, "POST", "/api/saasApp/createWithTurnstile",
                    Map.of("Authorization", "Bearer " + bobToken, "Sec-Fetch-Site", "cross-site",
                            "Content-Type", "application/json", "CF-Turnstile-Response", "tok-1"),
                    "{\"label\":\"a\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(403, crossSiteSecFetch.status, crossSiteSecFetch.body());

            var nonJson = TestSupport.request(port, "POST", "/api/saasApp/createWithTurnstile",
                    Map.of("Authorization", "Bearer " + bobToken, "Content-Type", "text/plain", "CF-Turnstile-Response", "tok-1"),
                    "raw-body".getBytes(StandardCharsets.UTF_8));
            assertEquals(415, nonJson.status, nonJson.body());

            var validWrite = TestSupport.request(port, "POST", "/api/saasApp/createWithTurnstile",
                    Map.of("Authorization", "Bearer " + bobToken, "Content-Type", "application/json",
                            "X-Forwarded-For", "198.51.100.7", "CF-Turnstile-Response", "tok-1"),
                    "{\"label\":\"first\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, validWrite.status, validWrite.body());
            assertEquals("\"Bob:198.51.100.7:tok-1:first\"", validWrite.body());

            // 3. @Write(EVERYONE) with Request + extra parameter is NOT a webhook: still blocks cross-origin and text/plain!
            var crossOriginEveryone = TestSupport.request(port, "POST", "/api/saasApp/openSignupForm",
                    Map.of("Origin", "https://evil.example", "Content-Type", "application/json", "CF-IPCountry", "US"),
                    "{\"email\":\"a@b.com\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(403, crossOriginEveryone.status, crossOriginEveryone.body());

            var okEveryone = TestSupport.request(port, "POST", "/api/saasApp/openSignupForm",
                    Map.of("Content-Type", "application/json", "X-Forwarded-For", "198.51.100.8", "CF-IPCountry", "US"),
                    "{\"email\":\"a@b.com\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, okEveryone.status, okEveryone.body());
            assertEquals("\"198.51.100.8:US:a@b.com\"", okEveryone.body());

            // 4. True webhook (@Write(EVERYONE) with ONLY Request) still bypasses Origin check and receives raw body.
            var hookReq = new Client(port, "").request("/api/saasApp/stripeWebhook")
                    .setHeader("Content-Type", "text/plain")
                    .header("Origin", "https://stripe.example")
                    .header("Stripe-Signature", "ok")
                    .POST(HttpRequest.BodyPublishers.ofString("evt_123"));
            assertEquals(204, Client.send(hookReq).status());

            // 5. @Read with User + Request + Paging works and passes stranger check.
            var paged = TestSupport.request(port, "GET", "/api/saasApp/myItems?page=1&size=10",
                    Map.of("Authorization", "Bearer " + bobToken), null);
            assertEquals(200, paged.status, paged.body());
            assertTrue(paged.body().contains("\"label\":\"first\""), paged.body());

            // 6. @Write with Job + User + Request replays deterministically across ask/resume and does NOT persist Authorization header.
            var jobStart = TestSupport.request(port, "POST", "/api/saasApp/generateJob",
                    Map.of("Authorization", "Bearer " + bobToken, "Content-Type", "application/json",
                            "Idempotency-Key", "job-req-1", "X-Forwarded-For", "203.0.113.55", "CF-IPCountry", "JP"),
                    "{\"prompt\":\"fox\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(202, jobStart.status, jobStart.body());

            // Verify Authorization header was stripped from persisted blade_job.request.
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select request from blade_job where key = 'job-req-1'")) {
                assertTrue(rs.next());
                String storedReq = rs.getString(1);
                assertTrue(storedReq.contains("203.0.113.55") && storedReq.contains("JP"), storedReq);
                assertFalse(storedReq.toLowerCase().contains("authorization") || storedReq.contains(bobToken), storedReq);
            }

            blade.answer(true);
            var jobDone = TestSupport.request(port, "POST", "/api/saasApp/generateJob",
                    Map.of("Authorization", "Bearer " + bobToken, "Content-Type", "application/json", "Idempotency-Key", "job-req-1"),
                    "{\"prompt\":\"fox\"}".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, jobDone.status, jobDone.body());
            assertEquals("\"Bob|203.0.113.55|JP|fox\"", jobDone.body());

            // 7. Request does NOT appear in blade.ts, OpenAPI, or MCP tool schemas.
            var clientOut = tempDir.resolve("blade.ts");
            Server.client(clientOut, new SaasApp());
            var ts = Files.readString(clientOut);
            assertTrue(ts.contains("geo:"), ts);
            assertTrue(ts.contains("createWithTurnstile:"), ts);
            assertFalse(ts.contains("stripeWebhook"), ts);
            assertFalse(ts.contains("req:"), ts);

            var openApi = TestSupport.get(port, "/openapi.json").body();
            assertTrue(openApi.contains("/api/saasApp/geo"), openApi);
            assertFalse(openApi.contains("\"name\":\"req\""), openApi);
            assertFalse(openApi.contains("\"req\":"), openApi);

            var mcpList = new Client(port, bobToken).post("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body();
            assertTrue(mcpList.contains("\"saasApp_geo\""), mcpList);
            assertTrue(mcpList.contains("\"saasApp_createWithTurnstile\""), mcpList);
            assertFalse(mcpList.contains("\"saasApp_stripeWebhook\""), mcpList);
            assertFalse(mcpList.contains("\"req\""), mcpList);

            // Normal action taking Request can also be invoked via MCP (gets default Request with caller IP).
            var mcpCall = new Client(port, bobToken).post("/mcp",
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"saasApp_inspectCaller\",\"arguments\":{}}}").body();
            assertTrue(mcpCall.contains("127.0.0.1") && mcpCall.contains("\"isError\":false"), mcpCall);

            // 8. Blade.Caller auto-fills a default local Request or accepts an explicit Request.
            assertEquals("127.0.0.1", blade.as(bobToken).call(SaasApp::inspectCaller, Optional.empty()));
            assertEquals("DE", blade.as(bobToken).call(SaasApp::inspectCaller, Request.of("", "CF-IPCountry", "DE"), Optional.of("CF-IPCountry")));
            assertNull(blade.as(bobToken).call(SaasApp::generateJob, Request.of("", "CF-IPCountry", "FR"), "cat"));
            blade.answer(true);
        }
    }
}
