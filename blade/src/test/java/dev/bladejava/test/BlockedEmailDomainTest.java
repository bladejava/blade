package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BlockedEmailDomainTest {

    static class App {
        @Read(EVERYONE)
        String ping() {
            return "ok";
        }
    }

    private static TestSupport.RawResponse post(int port, String cookie, String path, String json) throws Exception {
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

    @Test
    void blockedEmailDomainsFromEnvRejectExactSubdomainAndCaseInsensitiveMatches() throws Exception {
        var db = Server.make()
                .withoutAutoAdmin()
                .env(Map.of("BLADE_BLOCKED_EMAIL_DOMAINS", "mailinator.com, TempMail.org"));
        try (var blade = db.run(new App())) {
            // Exact match rejected with 400 at field "email"
            var exact = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Spam\",\"email\":\"spam@mailinator.com\",\"password\":\"password-12345\"}");
            assertEquals(400, exact.status, exact.body());
            assertEquals("email", TestSupport.Json.asString(exact.jsonObject().get("field")));
            assertEquals("invalid", TestSupport.Json.asString(exact.jsonObject().get("code")));

            // Case-insensitive match rejected
            var upper = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Upper\",\"email\":\"USER@TEMPMAIL.ORG\",\"password\":\"password-12345\"}");
            assertEquals(400, upper.status, upper.body());
            assertEquals("email", TestSupport.Json.asString(upper.jsonObject().get("field")));

            // Subdomain match rejected
            var sub = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Sub\",\"email\":\"bot@a.mailinator.com\",\"password\":\"password-12345\"}");
            assertEquals(400, sub.status, sub.body());
            assertEquals("email", TestSupport.Json.asString(sub.jsonObject().get("field")));

            // Lookalike suffix (not a subdomain) is allowed
            var lookalike = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Ok\",\"email\":\"ok@notmailinator.com\",\"password\":\"password-12345\"}");
            assertEquals(200, lookalike.status, lookalike.body());

            // Normal domain is allowed
            var normal = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Carol\",\"email\":\"carol@example.com\",\"password\":\"password-12345\"}");
            assertEquals(200, normal.status, normal.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void blockedEmailDomainsConfiguredDynamicallyViaBladeSettingsTakeEffectImmediately() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            var adminRes = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin@company.test\",\"password\":\"admin-pass-12345\"}");
            assertEquals(200, adminRes.status, adminRes.body());
            var adminCookie = adminRes.header("set-cookie").split(";", 2)[0];

            var save = post(blade.port(), adminCookie, "/api/blade/settings/blade",
                    "{\"version\":0,\"values\":{\"blockedEmailDomains\":\"guerrillamail.com, yopmail.com\"}}");
            assertEquals(200, save.status, save.body());

            var blocked = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Burner\",\"email\":\"try@sub.guerrillamail.com\",\"password\":\"password-12345\"}");
            assertEquals(400, blocked.status, blocked.body());
            assertEquals("email", TestSupport.Json.asString(blocked.jsonObject().get("field")));

            var allowed = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Real\",\"email\":\"real@company.test\",\"password\":\"password-12345\"}");
            assertEquals(200, allowed.status, allowed.body());
        } finally {
            db.drop();
        }
    }
}
