package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Read;
import dev.bladejava.Secret;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Settings;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Step 3 tests for the /blade admin page, /blade/account, self-contained HTML/CSS/JS, and admin APIs. */
class BladeAdminPageTest {

    record Mailer(Secret apiKey, String from) implements Settings {}

    static class ConsoleApp {
        @Write(EVERYONE)
        void addNote(String body) {
            Db.run("insert into note(body) values(?)", body);
        }

        @Read(role = "ops")
        String opsView() {
            return "ops-ok";
        }

        @Read(ANY_USER)
        String ping(User me) {
            return "pong:" + me.name();
        }

        @Write(ADMIN)
        String risky(Job job) {
            if (!job.ask("Approve risky task?")) return "declined";
            return job.once(this::flakyOnce);
        }

        String flakyOnce() {
            throw new RuntimeException("boom");
        }
    }

    private static TestSupport.RawResponse post(int port, String cookie, String path, String json, String extra) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var sb = new StringBuilder("POST ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null) sb.append("Cookie: ").append(cookie).append("\r\nSec-Fetch-Site: same-origin\r\n");
        sb.append("Content-Type: application/json\r\n");
        if (extra != null) sb.append(extra);
        sb.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        byte[] head = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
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

    private static String cookieOf(TestSupport.RawResponse res) {
        return res.header("set-cookie").split(";", 2)[0];
    }

    @Test
    void bladePageAccessControlSelfContainedHtmlAndFullAdminApis() throws Exception {
        var db = Server.make("create table note(id bigint generated always as identity primary key, body text not null)").withoutAutoAdmin();
        try (var blade = db.run(new ConsoleApp(), Mailer.class)) {
            // Unauthenticated /blade redirects to /blade/login
            var anon = get(blade.port(), null, "/blade");
            assertEquals(302, anon.status);
            assertEquals("/blade/login", anon.header("location"));

            var loginPage = get(blade.port(), null, "/blade/login");
            assertEquals(200, loginPage.status);
            assertTrue(loginPage.body().contains("Sign in"));
            TestSupport.assertFramingHeaders(loginPage);

            // /blade/reset/{token} renders self-contained reset page with safe script escaping
            var resetPage = get(blade.port(), null, "/blade/reset/tok-abc%3C%2Fscript%3E");
            assertEquals(200, resetPage.status);
            assertTrue(resetPage.body().contains("Reset password"));
            assertFalse(resetPage.body().contains("</script><"), "Token must be safely escaped in inline script");
            assertFalse(resetPage.body().contains("https://") || resetPage.body().contains("http://"));
            TestSupport.assertFramingHeaders(resetPage);

            // Create admin (first user) and regular user (second user)
            var adminRes = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin@app.test\",\"password\":\"admin-pass-12345\"}", "");
            var adminCookie = cookieOf(adminRes);
            var adminBearer = TestSupport.Json.asString(adminRes.jsonObject().get("token"));

            var userRes = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Bob\",\"email\":\"bob@app.test\",\"password\":\"bob-pass-1234567\"}", "");
            var userCookie = cookieOf(userRes);

            // Non-admin browser user gets 403 on /blade, but 200 on /blade/account
            assertEquals(403, get(blade.port(), userCookie, "/blade").status);
            var acctPage = get(blade.port(), userCookie, "/blade/account");
            assertEquals(200, acctPage.status);
            assertTrue(acctPage.body().contains("Personal API Tokens"));

            // Admin Bearer token is FORBIDDEN on /blade!
            var bearerBlade = TestSupport.rawExchange(blade.port(), "GET /blade HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                    + "\r\nAuthorization: Bearer " + adminBearer + "\r\nConnection: close\r\n\r\n");
            assertEquals(403, bearerBlade.status);

            // Admin browser cookie gets 200 self-contained HTML
            var htmlRes = get(blade.port(), adminCookie, "/blade");
            assertEquals(200, htmlRes.status);
            TestSupport.assertFramingHeaders(htmlRes);
            var html = htmlRes.body();
            assertFalse(html.contains("https://") || html.contains("http://"), "Zero external requests allowed in /blade HTML");
            assertTrue(html.contains("prefers-color-scheme: dark"), "Dark mode support required");
            assertTrue(html.contains("max-width: 480px"), "390px mobile responsive support required");
            assertTrue(html.contains("--radius: 4px") && html.contains("--radius-sm: 3px"), "4px/3px sharp radius required");
            assertTrue(html.contains("Questions") && html.contains("Settings") && html.contains("Jobs")
                    && html.contains("Users") && html.contains("Tables") && html.contains("Actions")
                    && html.contains("AI Usage") && html.contains("Tokens"));

            // Ordinary user creates, uses, lists, and deletes their own personal API token
            var tokCreate = post(blade.port(), userCookie, "/api/blade/createToken", "{\"name\":\"cli-bot\"}", "");
            assertEquals(200, tokCreate.status, tokCreate.body());
            long tokId = TestSupport.Json.asLong(tokCreate.jsonObject().get("id"));
            var apiTok = TestSupport.Json.asString(tokCreate.jsonObject().get("token"));
            assertTrue(apiTok.startsWith("blade_tok_"));
            assertTrue(get(blade.port(), userCookie, "/api/blade/tokens").body().contains("cli-bot"));

            // API token calls normal action as Bob
            var pingRes = TestSupport.rawExchange(blade.port(), "GET /api/consoleApp/ping HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                    + "\r\nAuthorization: Bearer " + apiTok + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, pingRes.status);
            assertEquals("\"pong:Bob\"", pingRes.body());

            // Delete token -> immediately 401
            assertEquals(204, post(blade.port(), userCookie, "/api/blade/deleteToken", "{\"id\":" + tokId + "}", "").status);
            var afterDel = TestSupport.rawExchange(blade.port(), "GET /api/consoleApp/ping HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                    + "\r\nAuthorization: Bearer " + apiTok + "\r\nConnection: close\r\n\r\n");
            assertEquals(401, afterDel.status);

            // Admin tables API: inserts a note, lists user tables (no blade_*), reads rows, rejects blade_user
            assertEquals(204, post(blade.port(), adminCookie, "/api/consoleApp/addNote", "{\"body\":\"hello table\"}", "").status);
            var tables = get(blade.port(), adminCookie, "/api/blade/admin/tables");
            assertEquals(200, tables.status, tables.body());
            assertTrue(tables.body().contains("\"name\":\"note\""));
            assertFalse(tables.body().contains("blade_user"));

            var rows = get(blade.port(), adminCookie, "/api/blade/admin/tables/note");
            assertEquals(200, rows.status, rows.body());
            assertTrue(rows.body().contains("hello table"));
            assertEquals(404, get(blade.port(), adminCookie, "/api/blade/admin/tables/blade_user").status);

            // Admin actions & users (shows discovered role "ops")
            var actions = get(blade.port(), adminCookie, "/api/blade/admin/actions");
            assertEquals(200, actions.status, actions.body());
            assertTrue(actions.body().contains("\"name\":\"consoleApp.opsView\""));
            var users = get(blade.port(), adminCookie, "/api/blade/admin/users");
            assertEquals(200, users.status, users.body());
            assertTrue(users.body().contains("\"ops\""), users.body());

            // OpenAPI includes the built-in blade.* admin & settings actions
            var openApi = get(blade.port(), adminCookie, "/openapi.json");
            assertEquals(200, openApi.status);
            for (var path : java.util.List.of("/api/blade/settings", "/api/blade/settings/{name}", "/api/blade/admin/users",
                    "/api/blade/admin/invites", "/api/blade/admin/tables", "/api/blade/admin/errors", "/api/blade/admin/usage",
                    "/api/blade/jobs", "/api/blade/questions")) {
                assertTrue(openApi.body().contains("\"" + path + "\""), "Missing " + path + " in /openapi.json");
            }

            // Admin stuck job flow: start risky -> approve question -> once fails -> stuck -> settle with happened
            var jobStart = post(blade.port(), adminCookie, "/api/consoleApp/risky", "{}", "Idempotency-Key: r1\r\n");
            assertEquals(202, jobStart.status);
            long jobId = TestSupport.Json.asLong(jobStart.jsonObject().get("job"));
            assertEquals(204, post(blade.port(), adminCookie, "/api/blade/jobs/" + jobId, "{\"answer\":true}", "").status);
            while (!get(blade.port(), adminCookie, "/api/blade/jobs/" + jobId).body().contains("\"state\":\"stuck\"")) {
                Thread.sleep(20);
            }
            assertEquals(204, post(blade.port(), adminCookie, "/api/blade/jobs/" + jobId, "{\"happened\":true,\"result\":\"manual-ok\"}", "").status);
            while (post(blade.port(), adminCookie, "/api/consoleApp/risky", "{}", "Idempotency-Key: r1\r\n").status == 202) {
                Thread.sleep(20);
            }
            assertEquals("\"manual-ok\"", post(blade.port(), adminCookie, "/api/consoleApp/risky", "{}", "Idempotency-Key: r1\r\n").body());
        } finally {
            db.drop();
        }
    }
}
