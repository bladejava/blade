package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.Login;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Secret;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Settings;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Step 3 adversarial security attack test suite covering every rule in Contract sections 3, 4, 5, and 21.
 */
class SecurityAttackTest {

    record Vault(Secret apiKey) implements Settings {}

    static class TargetApp {
        @Write(ANY_USER)
        String mutate(User me, String note) {
            return me.name() + ":" + note;
        }

        @Write(EVERYONE)
        String openWrite(String text) {
            return "open:" + text;
        }

        @Write(EVERYONE)
        void hook(Request request) {
            if (!request.header("X-Sig").equals("valid")) throw new Problem("bad sig");
        }

        @Read(role = "finance")
        String payroll() {
            return "payroll-data";
        }

        @Write(ADMIN)
        String gatedJob(Job job) {
            return job.ask("Approve?") ? "yes" : "no";
        }

        @Write(ADMIN)
        String onceJob(Job job) {
            return job.once(this::boom);
        }

        String boom() {
            throw new RuntimeException("failed");
        }

        @Read(EVERYONE)
        String peekSecret() {
            return Settings.get(Vault.class).apiKey().toString();
        }
    }

    static class TestIdp implements Login {
        @Override
        public Optional<String> page(String back, String state) {
            return Optional.of("https://idp.example/login?state=" + state);
        }

        @Override
        public Person person(Request request) {
            return new Person("u1", "OAuthUser");
        }
    }

    private static TestSupport.RawResponse rawPost(int port, String path, String headers, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        byte[] head = ("POST " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n" + headers
                + "Content-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + bytes.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(bytes, 0, all, head.length, bytes.length);
        return TestSupport.rawExchange(port, all);
    }

    private static TestSupport.RawResponse rawGet(int port, String path, String headers) throws Exception {
        return TestSupport.rawExchange(port, "GET " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n" + headers + "Connection: close\r\n\r\n");
    }

    private static String cookieOf(TestSupport.RawResponse res) {
        return res.header("set-cookie").split(";", 2)[0];
    }

    @Test
    void csrfAttackVectorsOnCookieWritesAreBlockedWhileSameOriginAndBearerWork() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new TargetApp())) {
            var signup = rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"Victim\",\"email\":\"v@ex.com\",\"password\":\"victim-password-123\"}");
            assertEquals(200, signup.status, signup.body());
            var cookie = cookieOf(signup);
            var bearer = TestSupport.Json.asString(signup.jsonObject().get("token"));

            // 1. Cookie write with Sec-Fetch-Site: cross-site -> 403
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: cross-site\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"csrf1\"}").status);

            // 2. Cookie write with Sec-Fetch-Site: same-site -> 403
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-site\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"csrf2\"}").status);

            // 3. Cookie write with Sec-Fetch-Site: none -> 403
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: none\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"csrf3\"}").status);

            // 4. Cookie write with NEITHER Sec-Fetch-Site NOR Origin -> 403
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"csrf4\"}").status);

            // 5. Cookie write with cross-origin Origin header -> 403
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nOrigin: http://evil.example\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"csrf5\"}").status);

            // 6. Cookie write with missing or non-JSON Content-Type -> 415
            assertEquals(415, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\n",
                    "{\"note\":\"no-ct\"}").status);
            assertEquals(415, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: text/plain\r\n",
                    "{\"note\":\"plain\"}").status);

            // 7. Cookie write with Sec-Fetch-Site: same-origin + application/json -> 200
            assertEquals(200, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"ok1\"}").status);

            // 8. Cookie write without Sec-Fetch-Site but matching Origin -> 200
            assertEquals(200, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + cookie + "\r\nOrigin: http://127.0.0.1:" + blade.port() + "\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"ok2\"}").status);

            // 9. Bearer without cookie skips CSRF check -> 200
            assertEquals(200, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Authorization: Bearer " + bearer + "\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"bearer-ok\"}").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void apiTokenAndForgedCredentialsCannotAccessBladeSettingsQuestionsOrStuckJobs() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new TargetApp(), Vault.class)) {
            var adminSignup = rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"Admin\",\"email\":\"admin@sec.test\",\"password\":\"admin-sec-pass-123\"}");
            var adminCookie = cookieOf(adminSignup);

            // Admin creates a Personal API Token
            var tokRes = rawPost(blade.port(), "/api/blade/createToken",
                    "Cookie: " + adminCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"name\":\"agent-token\"}");
            assertEquals(200, tokRes.status, tokRes.body());
            var apiToken = TestSupport.Json.asString(tokRes.jsonObject().get("token"));

            // Start an asking job and a stuck job
            var askJob = rawPost(blade.port(), "/api/targetApp/gatedJob",
                    "Cookie: " + adminCookie + "\r\nSec-Fetch-Site: same-origin\r\nIdempotency-Key: g1\r\nContent-Type: application/json\r\n", "{}");
            long askId = TestSupport.Json.asLong(askJob.jsonObject().get("job"));
            var stuckJob = rawPost(blade.port(), "/api/targetApp/onceJob",
                    "Cookie: " + adminCookie + "\r\nSec-Fetch-Site: same-origin\r\nIdempotency-Key: o1\r\nContent-Type: application/json\r\n", "{}");
            long stuckId = TestSupport.Json.asLong(stuckJob.jsonObject().get("job"));

            // Forged cookie -> 401 on protected action, 302 on /blade, 401 on settings
            assertEquals(401, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: blade=forged-cookie-value\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"x\"}").status);
            assertEquals(302, rawGet(blade.port(), "/blade", "Cookie: blade=forged-cookie-value\r\n").status);
            assertEquals(401, rawGet(blade.port(), "/api/blade/settings", "Cookie: blade=forged-cookie-value\r\n").status);

            // Forged Bearer -> 401
            assertEquals(401, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Authorization: Bearer blade_tok_forged\r\nContent-Type: application/json\r\n", "{\"note\":\"x\"}").status);

            // Valid Admin Personal API Token CAN call actions...
            assertEquals(200, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Authorization: Bearer " + apiToken + "\r\nContent-Type: application/json\r\n", "{\"note\":\"from-bot\"}").status);

            // ...but is STRICTLY FORBIDDEN (403) on /blade, settings, questions, answering jobs, settling stuck jobs, admin APIs, tokens!
            var auth = "Authorization: Bearer " + apiToken + "\r\n";
            assertEquals(403, rawGet(blade.port(), "/blade", auth).status);
            assertEquals(403, rawGet(blade.port(), "/api/blade/settings", auth).status);
            assertEquals(403, rawPost(blade.port(), "/api/blade/settings/Vault", auth + "Content-Type: application/json\r\n",
                    "{\"version\":0,\"values\":{\"apiKey\":\"stolen\"}}").status);
            assertEquals(403, rawGet(blade.port(), "/api/blade/questions", auth).status);
            assertEquals(403, rawPost(blade.port(), "/api/blade/jobs/" + askId, auth + "Content-Type: application/json\r\n",
                    "{\"answer\":true}").status);
            assertEquals(403, rawPost(blade.port(), "/api/blade/jobs/" + stuckId, auth + "Content-Type: application/json\r\n",
                    "{\"stop\":true}").status);
            assertEquals(403, rawGet(blade.port(), "/api/blade/admin/users", auth).status);
            assertEquals(403, rawGet(blade.port(), "/api/blade/tokens", auth).status);
        } finally {
            db.drop();
        }
    }

    @Test
    void weakPasswordsTotpReplayTotpBruteForceAndGuessedPasswordsAreBlocked() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new TargetApp())) {
            // Weak password (< 10 chars) refused on signup
            var weak = rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"Weak\",\"email\":\"weak@ex.com\",\"password\":\"short1234\"}");
            assertEquals(400, weak.status, weak.body());
            assertTrue(weak.body().contains("10"), weak.body());

            // Valid signup + enable 2FA
            var ok = rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"User\",\"email\":\"user@ex.com\",\"password\":\"strong-pass-1234\"}");
            var cookie = cookieOf(ok);
            var setup = rawPost(blade.port(), "/api/blade/setup2fa",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n", "{}");
            var secret = TestSupport.Json.asString(setup.jsonObject().get("secret"));
            var step0Code = Server.totpCodeAt(secret, Instant.now());
            assertEquals(200, rawPost(blade.port(), "/api/blade/enable2fa",
                    "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"code\":\"" + step0Code + "\"}").status);

            // Login triggers 2FA; REPLAYING the same TOTP code used at enable MUST FAIL!
            var login1 = rawPost(blade.port(), "/api/blade/login", "Content-Type: application/json\r\n",
                    "{\"email\":\"user@ex.com\",\"password\":\"strong-pass-1234\"}");
            var pendingCookie = cookieOf(login1);
            assertEquals(401, rawPost(blade.port(), "/api/blade/login/2fa",
                    "Cookie: " + pendingCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"code\":\"" + step0Code + "\"}").status, "Replayed TOTP code must be rejected");

            // 5 consecutive wrong TOTP codes trigger progressive backoff (429 on 6th try)
            for (int i = 0; i < 4; i++) {
                assertEquals(401, rawPost(blade.port(), "/api/blade/login/2fa",
                        "Cookie: " + pendingCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                        "{\"code\":\"000000\"}").status);
            }
            // Now 5 failures recorded -> 6th attempt within backoff window gets 429!
            assertEquals(429, rawPost(blade.port(), "/api/blade/login/2fa",
                    "Cookie: " + pendingCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"code\":\"000000\"}").status, "6th TOTP try after 5 failures must be throttled with 429");

            // Wrong passwords slow everybody down for this account, and keep nobody out
            for (int i = 0; i < 3; i++) {
                assertEquals(401, rawPost(blade.port(), "/api/blade/login", "Content-Type: application/json\r\n",
                        "{\"email\":\"user@ex.com\",\"password\":\"wrong-password-123\"}").status);
            }
            assertEquals(200, rawPost(blade.port(), "/api/blade/login", "Content-Type: application/json\r\n",
                    "{\"email\":\"user@ex.com\",\"password\":\"strong-pass-1234\"}").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void blockImmediatelyRevokesSessionsAndTokensAndRoleEscalationIsBlocked() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new TargetApp())) {
            var adminCookie = cookieOf(rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"Admin\",\"email\":\"a@blk.test\",\"password\":\"admin-pass-12345\"}"));
            var bobSignup = rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"Bob\",\"email\":\"bob@blk.test\",\"password\":\"bob-pass-1234567\"}");
            long bobId = TestSupport.Json.asLong(bobSignup.jsonObject().get("id"));
            var bobCookie = cookieOf(bobSignup);

            // Bob creates a personal API token
            var tok = TestSupport.Json.asString(rawPost(blade.port(), "/api/blade/createToken",
                    "Cookie: " + bobCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"name\":\"bob-tok\"}").jsonObject().get("token"));

            // Role escalation: Bob without "finance" role gets 403
            assertEquals(403, rawGet(blade.port(), "/api/targetApp/payroll", "Cookie: " + bobCookie + "\r\n").status);
            assertEquals(403, rawGet(blade.port(), "/api/targetApp/payroll", "Authorization: Bearer " + tok + "\r\n").status);

            // Admin blocks Bob -> BOTH Bob's cookie session AND Bob's API token immediately return 401!
            assertEquals(204, rawPost(blade.port(), "/api/blade/admin/users/" + bobId + "/block",
                    "Cookie: " + adminCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"blocked\":true}").status);

            assertEquals(401, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Cookie: " + bobCookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"after-block\"}").status);
            assertEquals(401, rawPost(blade.port(), "/api/targetApp/mutate",
                    "Authorization: Bearer " + tok + "\r\nContent-Type: application/json\r\n",
                    "{\"note\":\"after-block-tok\"}").status);

            // Blocked user cannot log back in -> 403
            assertEquals(403, rawPost(blade.port(), "/api/blade/login", "Content-Type: application/json\r\n",
                    "{\"email\":\"bob@blk.test\",\"password\":\"bob-pass-1234567\"}").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void webhookSkipsOriginAndContentTypeWhileNonWebhookAndRateLimitsAndOAuthStateAreEnforced() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new TargetApp(), new TestIdp(), new Vault(new Secret("super-secret-dont-leak")))) {
            // Webhook bypasses Origin & Content-Type checks and is NOT rate-limited at 60/min
            for (int i = 0; i < 65; i++) {
                var hook = rawPost(blade.port(), "/api/targetApp/hook",
                        "Origin: https://stripe.external\r\nContent-Type: text/plain\r\nX-Sig: valid\r\n", "payload-" + i);
                assertEquals(204, hook.status, "Webhook call " + i + " should pass: " + hook.body());
            }

            // Non-webhook EVERYONE write rejects cross-origin Origin (403) and text/plain (415)
            assertEquals(403, rawPost(blade.port(), "/api/targetApp/openWrite",
                    "Origin: https://evil.example\r\nContent-Type: application/json\r\n", "{\"text\":\"x\"}").status);
            assertEquals(415, rawPost(blade.port(), "/api/targetApp/openWrite",
                    "Content-Type: text/plain\r\n", "{\"text\":\"x\"}").status);

            // Non-webhook EVERYONE write is IP rate-limited to 60/min (61st returns 429)
            for (int i = 0; i < 60; i++) {
                assertEquals(200, rawPost(blade.port(), "/api/targetApp/openWrite",
                        "Content-Type: application/json\r\n", "{\"text\":\"ok\"}").status);
            }
            assertEquals(429, rawPost(blade.port(), "/api/targetApp/openWrite",
                    "Content-Type: application/json\r\n", "{\"text\":\"over\"}").status, "61st EVERYONE write must be 429");

            // Signup is rate-limited to 10/hour per IP (11th returns 429)
            for (int i = 0; i < 10; i++) {
                assertEquals(200, rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                        "{\"name\":\"U" + i + "\",\"email\":\"u" + i + "@lim.test\",\"password\":\"valid-password-123\"}").status);
            }
            assertEquals(429, rawPost(blade.port(), "/api/blade/signup", "Content-Type: application/json\r\n",
                    "{\"name\":\"U10\",\"email\":\"u10@lim.test\",\"password\":\"valid-password-123\"}").status, "11th signup in 1 hour must be 429");

            // OAuth state CSRF attack: forged state rejected with 400
            assertEquals(400, rawGet(blade.port(), "/api/blade/login/testidp/callback?state=forged-state", "").status);

            // GET /api/blade/login/{name} is IP rate-limited (60/min) to prevent blade_oauth_state table bloat DoS
            for (int i = 0; i < 60; i++) {
                assertEquals(302, rawGet(blade.port(), "/api/blade/login/testidp", "").status, "OAuth start " + i + " should redirect");
            }
            assertEquals(429, rawGet(blade.port(), "/api/blade/login/testidp", "").status,
                    "61st GET /api/blade/login/{name} in 1 minute must be rate-limited with 429");
            try (var conn = java.sql.DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select count(*) from blade_oauth_state")) {
                assertTrue(rs.next());
                assertEquals(60, rs.getInt(1), "Rate-limited requests must not insert into blade_oauth_state");
            }

            // Secret never leaks through toString()
            var peek = rawGet(blade.port(), "/api/targetApp/peekSecret", "");
            assertEquals(200, peek.status);
            assertEquals("\"***\"", peek.body());
            assertFalse(peek.body().contains("super-secret-dont-leak"));
        } finally {
            db.drop();
        }
    }
}
