package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Login;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Step 3 tests for password auth, PBKDF2 600k, sessions, roles, invites, first admin, TOTP 2FA, recovery codes, and custom Login. */
class LoginAndTwoFactorTest {

    static class AuthApp {
        @Read(role = "finance")
        String financeReport(User me) {
            return "report:" + me.name() + ":" + me.has("finance");
        }

        @Write(role = "finance")
        String approveExpense(Job job, String item) {
            return job.ask("finance", "Approve " + item + "?") ? "approved:" + item : "rejected:" + item;
        }

        @Write(ANY_USER)
        String requestApproval(Job job, String item) {
            return job.ask("Approve " + item + "?") ? "approved:" + item : "rejected:" + item;
        }

        @Read(GUEST)
        long guestId(User me) {
            return me.id();
        }

        @Read(ANY_USER)
        String whoAmI(User me) {
            return me.id() + ":" + me.name() + ":" + me.admin();
        }

        @Read(EVERYONE)
        List<String> allLogins() {
            return Db.list(String.class, "select login || ':' || login_id || ':' || user_id from logins order by login, login_id");
        }
    }

    static class FakeOAuth implements Login {
        @Override
        public Optional<String> page(String back, String state) {
            return Optional.of("https://idp.example/auth?back=" + back + "&state=" + state);
        }

        @Override
        public Person person(Request request) {
            var code = request.query("code");
            if (code.equals("bad")) throw new Problem("Bad code");
            return new Person("ext-" + code, "User " + code);
        }
    }

    static class SmsCode implements Login {
        @Override
        public Person person(Request request) {
            var map = dev.bladejava.Json.read(request.body(), SmsBody.class);
            if (!map.code().equals("999999")) throw new Problem("Wrong SMS code");
            return new Person(map.phone(), "Phone " + map.phone());
        }

        record SmsBody(String phone, String code) {}
    }

    private static TestSupport.RawResponse post(int port, String cookie, String path, String json, String extraHeaders) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        var sb = new StringBuilder();
        sb.append("POST ").append(path).append(" HTTP/1.1\r\n");
        sb.append("Host: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null && !cookie.isEmpty()) {
            sb.append("Cookie: ").append(cookie).append("\r\n");
            sb.append("Sec-Fetch-Site: same-origin\r\n");
        }
        sb.append("Content-Type: application/json\r\n");
        if (extraHeaders != null && !extraHeaders.isEmpty()) sb.append(extraHeaders);
        sb.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        byte[] head = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return TestSupport.rawExchange(port, all);
    }

    private static TestSupport.RawResponse get(int port, String cookie, String path) throws Exception {
        return get(port, cookie, path, "");
    }

    private static TestSupport.RawResponse get(int port, String cookie, String path, String extraHeaders) throws Exception {
        var sb = new StringBuilder();
        sb.append("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (cookie != null && !cookie.isEmpty()) sb.append("Cookie: ").append(cookie).append("\r\n");
        if (extraHeaders != null && !extraHeaders.isEmpty()) sb.append(extraHeaders);
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    private static String extractCookie(TestSupport.RawResponse res) {
        var sc = res.header("set-cookie");
        assertTrue(sc != null && sc.startsWith("blade=") && sc.contains("HttpOnly") && sc.contains("SameSite=Lax"), "Bad Set-Cookie: " + sc);
        return sc.split(";", 2)[0];
    }

    @Test
    void theAccountIsDoneInPersonWithTheSessionOfALoginAndInNoOtherWay() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new AuthApp())) {
            var signup = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Ann\",\"email\":\"ann@example.com\",\"password\":\"very-strong-password\"}", "");
            var cookie = extractCookie(signup);

            // An app on a phone has no cookie: the token of its login does what the browser does.
            var bearer = "Authorization: Bearer " + TestSupport.Json.asString(signup.jsonObject().get("token")) + "\r\n";
            assertEquals("\"Ann B\"", post(blade.port(), null, "/api/blade/changeName", "{\"name\":\"Ann B\"}", bearer).body());

            // The same key makes another token: what is done in person is not kept to be repeated, as tokens and passwords are in it.
            var first = post(blade.port(), cookie, "/api/blade/createToken", "{\"name\":\"a\"}", "Idempotency-Key: k1\r\n");
            var second = post(blade.port(), cookie, "/api/blade/createToken", "{\"name\":\"a\"}", "Idempotency-Key: k1\r\n");
            assertEquals(200, first.status, first.body());
            assertNotEquals(first.jsonObject().get("token"), second.jsonObject().get("token"));

            // A model is no person: MCP offers the program's actions and none of these. They are in OpenAPI like any other.
            var tools = post(blade.port(), cookie, "/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}", "").body();
            assertTrue(tools.contains("authApp_whoAmI") && !tools.contains("blade_changeName") && !tools.contains("blade_createToken"), tools);
            var call = post(blade.port(), cookie, "/mcp",
                    "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"blade_changeName\",\"arguments\":{\"name\":\"Eve\"}}}", "").body();
            assertTrue(call.contains("Unknown tool: blade_changeName"), call);
            assertTrue(get(blade.port(), cookie, "/api/blade/me").body().contains("Ann B"));
            assertTrue(get(blade.port(), cookie, "/openapi.json").body().contains("/api/blade/changePassword"));
        } finally {
            db.drop();
        }
    }

    @Test
    void passwordSignupLoginPbkdf2600kSessionExpiryPasswordChangeAndDeleteAccount() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new AuthApp())) {
            // First local signup becomes admin
            var s1 = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Alice\",\"email\":\"alice@example.com\",\"password\":\"very-strong-password\"}", "");
            assertEquals(200, s1.status, s1.body());
            assertTrue(TestSupport.Json.asBool(s1.jsonObject().get("admin")));
            var cookie1 = extractCookie(s1);

            // Verify PBKDF2 600,000 rounds in Postgres
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select password_hash from blade_user where email = 'alice@example.com'")) {
                assertTrue(rs.next());
                assertTrue(rs.getString(1).startsWith("pbkdf2$600000$"), "Must use PBKDF2 600k rounds: " + rs.getString(1));
            }

            // Second login creates a second session
            var s2 = post(blade.port(), null, "/api/blade/login",
                    "{\"email\":\"alice@example.com\",\"password\":\"very-strong-password\"}", "");
            assertEquals(200, s2.status, s2.body());
            var cookie2 = extractCookie(s2);
            assertNotEquals(cookie1, cookie2);

            // A wrong current password or a short new one changes nothing
            var wrongCurrent = post(blade.port(), cookie2, "/api/blade/changePassword",
                    "{\"currentPassword\":\"not-the-password\",\"newPassword\":\"brand-new-strong-pw\"}", "");
            assertEquals(400, wrongCurrent.status, wrongCurrent.body());
            assertTrue(wrongCurrent.body().contains("currentPassword"), wrongCurrent.body());
            var tooShort = post(blade.port(), cookie2, "/api/blade/changePassword",
                    "{\"currentPassword\":\"very-strong-password\",\"newPassword\":\"short\"}", "");
            assertEquals(400, tooShort.status, tooShort.body());
            assertEquals(200, get(blade.port(), cookie1, "/api/authApp/whoAmI").status, "nothing changed, so session 1 lives");

            // Change password on session 2 -> invalidates session 1!
            var ch = post(blade.port(), cookie2, "/api/blade/changePassword",
                    "{\"currentPassword\":\"very-strong-password\",\"newPassword\":\"brand-new-strong-pw\"}", "");
            assertEquals(204, ch.status, ch.body());
            assertEquals(401, get(blade.port(), cookie1, "/api/authApp/whoAmI").status, "Old session must be revoked after password change");
            assertEquals(200, get(blade.port(), cookie2, "/api/authApp/whoAmI").status);

            // Update display name
            var rename = post(blade.port(), cookie2, "/api/blade/changeName", "{\"name\":\"Alice Prime\"}", "");
            assertEquals(200, rename.status, rename.body());
            assertTrue(get(blade.port(), cookie2, "/api/authApp/whoAmI").body().contains("Alice Prime"));

            // Session expires after 30 days of inactivity
            blade.advance(Duration.ofDays(31));
            assertEquals(401, get(blade.port(), cookie2, "/api/authApp/whoAmI").status, "Session must expire after 30 days inactive");

            // Login again and delete account
            var s3 = post(blade.port(), null, "/api/blade/login",
                    "{\"email\":\"alice@example.com\",\"password\":\"brand-new-strong-pw\"}", "");
            assertEquals(200, s3.status);
            var cookie3 = extractCookie(s3);
            var oldLogin = post(blade.port(), null, "/api/blade/login",
                    "{\"email\":\"alice@example.com\",\"password\":\"very-strong-password\"}", "");
            assertEquals(401, oldLogin.status, "the old password no longer works");
            assertEquals(400, post(blade.port(), cookie3, "/api/blade/deleteAccount", "{\"password\":\"very-strong-password\"}", "").status);
            var del = post(blade.port(), cookie3, "/api/blade/deleteAccount", "{\"password\":\"brand-new-strong-pw\"}", "");
            assertEquals(204, del.status, del.body());
            assertEquals(401, get(blade.port(), cookie3, "/api/authApp/whoAmI").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void guestSignupKeepsSameUserIdWithNewSession() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new AuthApp())) {
            var g = get(blade.port(), null, "/api/authApp/guestId");
            assertEquals(200, g.status);
            var guestCookie = extractCookie(g);
            long guestId = Long.parseLong(g.body().strip());

            var signed = post(blade.port(), guestCookie, "/api/blade/signup",
                    "{\"name\":\"GuestNowMember\",\"email\":\"guest@example.com\",\"password\":\"guest-password-123\"}", "");
            assertEquals(200, signed.status, signed.body());
            assertEquals(guestId, TestSupport.Json.asLong(signed.jsonObject().get("id")));
            var memberCookie = extractCookie(signed);
            assertNotEquals(guestCookie, memberCookie);
            assertEquals(401, get(blade.port(), guestCookie, "/api/authApp/whoAmI").status, "Old guest cookie must be replaced");
            assertTrue(get(blade.port(), memberCookie, "/api/authApp/whoAmI").body().startsWith("\"" + guestId + ":GuestNowMember"));
        } finally {
            db.drop();
        }
    }

    @Test
    void rolesProtectActionsAndJobAskByRole() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new AuthApp())) {
            var adminCookie = extractCookie(post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"a@ex.com\",\"password\":\"admin-password-123\"}", ""));
            var bobRes = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Bob\",\"email\":\"b@ex.com\",\"password\":\"bob-password-12345\"}", "");
            long bobId = TestSupport.Json.asLong(bobRes.jsonObject().get("id"));
            var bobCookie = extractCookie(bobRes);
            var cidCookie = extractCookie(post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Cid\",\"email\":\"c@ex.com\",\"password\":\"cid-password-12345\"}", ""));

            // Admin can call role="finance" directly; Bob & Cid get 403
            assertEquals(200, get(blade.port(), adminCookie, "/api/authApp/financeReport").status);
            assertEquals(403, get(blade.port(), bobCookie, "/api/authApp/financeReport").status);
            assertEquals(403, get(blade.port(), cidCookie, "/api/authApp/financeReport").status);

            // Admin grants "finance" role to Bob
            assertEquals(204, post(blade.port(), adminCookie, "/api/blade/admin/users/" + bobId + "/roles",
                    "{\"roles\":[\"finance\"]}", "").status);
            var bobReport = get(blade.port(), bobCookie, "/api/authApp/financeReport");
            assertEquals(200, bobReport.status, bobReport.body());
            assertEquals("\"report:Bob:true\"", bobReport.body());

            // Start role-based approval job: Bob sees & answers it; Cid does NOT
            var start = post(blade.port(), bobCookie, "/api/authApp/approveExpense", "{\"item\":\"laptop\"}", "Idempotency-Key: exp-1\r\n");
            assertEquals(202, start.status, start.body());
            long jobId = TestSupport.Json.asLong(start.jsonObject().get("job"));

            assertTrue(get(blade.port(), bobCookie, "/api/blade/questions").body().contains("Approve laptop?"));
            assertTrue(get(blade.port(), adminCookie, "/api/blade/questions").body().contains("Approve laptop?"));
            assertEquals("{\"questions\":[]}", get(blade.port(), cidCookie, "/api/blade/questions").body());
            assertEquals(404, post(blade.port(), cidCookie, "/api/blade/jobs/" + jobId, "{\"answer\":true}", "").status);

            assertEquals(204, post(blade.port(), bobCookie, "/api/blade/jobs/" + jobId, "{\"answer\":true}", "").status);
            while (post(blade.port(), bobCookie, "/api/authApp/approveExpense", "{\"item\":\"laptop\"}", "Idempotency-Key: exp-1\r\n").status == 202) {
                Thread.sleep(20);
            }
            assertEquals("\"approved:laptop\"", post(blade.port(), bobCookie, "/api/authApp/approveExpense", "{\"item\":\"laptop\"}", "Idempotency-Key: exp-1\r\n").body());
        } finally {
            db.drop();
        }
    }

    @Test
    void inviteOnlySignupAndOnlineFirstAdminOneTimeLink() throws Exception {
        var db = Server.make().online().withoutAutoAdmin().env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = db.run(new AuthApp())) {
            // Online mode creates a one-time first admin setup link
            var setupToken = Server.firstAdminToken(blade).orElseThrow();
            var claim = post(blade.port(), null, "/api/blade/setup",
                    "{\"token\":\"" + setupToken + "\",\"name\":\"Root\",\"email\":\"root@ex.com\",\"password\":\"root-online-pass-1\"}", "");
            assertEquals(200, claim.status, claim.body());
            assertTrue(claim.header("set-cookie").contains("Secure"), "Online cookie must include Secure: " + claim.header("set-cookie"));
            var adminCookie = extractCookie(claim);

            // Reusing the first-admin setup link fails
            assertEquals(400, post(blade.port(), null, "/api/blade/setup",
                    "{\"token\":\"" + setupToken + "\",\"name\":\"Attacker\",\"email\":\"evil@ex.com\",\"password\":\"evil-online-pass-1\"}", "").status);

            // Open signup refused when BLADE_SIGNUP=invite
            assertEquals(400, post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"NoInvite\",\"email\":\"no@ex.com\",\"password\":\"no-invite-pass-123\"}", "").status);

            // Admin generates one-time invite link -> works once, fails on reuse
            var invRes = post(blade.port(), adminCookie, "/api/blade/admin/invites", "{}", "");
            assertEquals(200, invRes.status, invRes.body());
            var invToken = TestSupport.Json.asString(invRes.jsonObject().get("token"));

            var ok = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Invited\",\"email\":\"inv@ex.com\",\"password\":\"invited-pass-12345\",\"invite\":\"" + invToken + "\"}", "");
            assertEquals(200, ok.status, ok.body());
            assertFalse(TestSupport.Json.asBool(ok.jsonObject().get("admin")));

            var reuse = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Reuser\",\"email\":\"re@ex.com\",\"password\":\"reuser-pass-123456\",\"invite\":\"" + invToken + "\"}", "");
            assertEquals(400, reuse.status, reuse.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void totpTwoFactorRecoveryCodesPasswordResetPreserves2faAndPolicyEnforcement() throws Exception {
        var db = Server.make().withoutAutoAdmin().env(Map.of("BLADE_2FA", "admin"));
        try (var blade = db.run(new AuthApp())) {
            var signup = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"tfa@ex.com\",\"password\":\"tfa-password-12345\"}", "");
            assertEquals(200, signup.status, signup.body());
            assertTrue(TestSupport.Json.asBool(signup.jsonObject().get("totpSetupRequired")));
            var cookie = extractCookie(signup);

            // With BLADE_2FA=admin, admin must enroll 2FA before calling protected actions
            assertEquals(403, get(blade.port(), cookie, "/api/authApp/financeReport").status);

            // Enroll TOTP 2FA
            var setup = post(blade.port(), cookie, "/api/blade/setup2fa", "{}", "");
            assertEquals(200, setup.status, setup.body());
            var secret = TestSupport.Json.asString(setup.jsonObject().get("secret"));

            // Verify totp_secret is encrypted at rest in Postgres
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select totp_secret from blade_user where email = 'tfa@ex.com'")) {
                assertTrue(rs.next());
                assertTrue(rs.getString(1).startsWith("enc:v1:"), "TOTP secret must be encrypted: " + rs.getString(1));
                assertFalse(rs.getString(1).contains(secret));
            }

            var code1 = Server.totpCodeAt(secret, Instant.now());
            var enable = post(blade.port(), cookie, "/api/blade/enable2fa", "{\"code\":\"" + code1 + "\"}", "");
            assertEquals(200, enable.status, enable.body());
            var recoveryCodes = TestSupport.Json.asArray(enable.jsonObject().get("recoveryCodes"));
            assertEquals(10, recoveryCodes.size());

            // Now admin can call protected actions
            assertEquals(200, get(blade.port(), cookie, "/api/authApp/financeReport").status);

            // Admin generates password reset link for themselves; resetting password does NOT skip 2FA!
            var resetLink = post(blade.port(), cookie, "/api/blade/admin/users/1/reset", "{}", "");
            var resetToken = TestSupport.Json.asString(resetLink.jsonObject().get("token"));
            assertEquals(204, post(blade.port(), null, "/api/blade/reset",
                    "{\"token\":\"" + resetToken + "\",\"newPassword\":\"reset-new-password-9\"}", "").status);

            // Login with new password -> STILL requires 2FA!
            var login = post(blade.port(), null, "/api/blade/login",
                    "{\"email\":\"tfa@ex.com\",\"password\":\"reset-new-password-9\"}", "");
            assertEquals(200, login.status, login.body());
            assertTrue(TestSupport.Json.asBool(login.jsonObject().get("requires2fa")));
            var pendingCookie = extractCookie(login);

            // Pending 2FA session cannot access protected action
            assertEquals(401, get(blade.port(), pendingCookie, "/api/authApp/financeReport").status);

            // Recovery code works ONCE and unlocks session
            var rec1 = TestSupport.Json.asString(recoveryCodes.get(0));
            assertEquals(200, post(blade.port(), pendingCookie, "/api/blade/login/2fa", "{\"code\":\"" + rec1 + "\"}", "").status);
            assertEquals(200, get(blade.port(), pendingCookie, "/api/authApp/financeReport").status);

            // Reusing the same recovery code on next login fails!
            var login2 = post(blade.port(), null, "/api/blade/login",
                    "{\"email\":\"tfa@ex.com\",\"password\":\"reset-new-password-9\"}", "");
            var pending2 = extractCookie(login2);
            assertEquals(401, post(blade.port(), pending2, "/api/blade/login/2fa", "{\"code\":\"" + rec1 + "\"}", "").status);

            // Advance 60s so a fresh TOTP code works
            blade.advance(Duration.ofSeconds(60));
            var freshCode = Server.totpCodeAt(secret, Instant.now().plusSeconds(60));
            assertEquals(200, post(blade.port(), pending2, "/api/blade/login/2fa", "{\"code\":\"" + freshCode + "\"}", "").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void twoFactorSetupPolicyBlocksJobAndFileEndpointsUntilEnrolled() throws Exception {
        var db = Server.make().withoutAutoAdmin().env(Map.of("BLADE_2FA", "admin"));
        try (var blade = db.run(new AuthApp())) {
            var adminSignup = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin2fa@ex.com\",\"password\":\"admin-2fa-pass-123\"}", "");
            assertEquals(200, adminSignup.status, adminSignup.body());
            var adminCookie = extractCookie(adminSignup);

            // Normal user is not subject to BLADE_2FA=admin and starts a job awaiting admin approval
            var userSignup = post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Bob\",\"email\":\"bob2fa@ex.com\",\"password\":\"bob-2fa-pass-12345\"}", "");
            assertEquals(200, userSignup.status, userSignup.body());
            var userCookie = extractCookie(userSignup);

            var started = post(blade.port(), userCookie, "/api/authApp/requestApproval",
                    "{\"item\":\"wire\"}", "Idempotency-Key: wire-1\r\n");
            assertEquals(202, started.status, started.body());
            long jobId = TestSupport.Json.asLong(started.jsonObject().get("job"));

            // Admin without 2FA must get 403 on job inspect, job settle, job SSE events, file upload, and file presign
            var jobGetBlocked = get(blade.port(), adminCookie, "/api/blade/jobs/" + jobId);
            assertEquals(403, jobGetBlocked.status, jobGetBlocked.body());
            assertTrue(jobGetBlocked.body().contains("Two-factor"), jobGetBlocked.body());

            var jobPostBlocked = post(blade.port(), adminCookie, "/api/blade/jobs/" + jobId, "{\"answer\":true}", "");
            assertEquals(403, jobPostBlocked.status, jobPostBlocked.body());
            assertTrue(jobPostBlocked.body().contains("Two-factor"), jobPostBlocked.body());

            var jobEventsBlocked = get(blade.port(), adminCookie, "/api/blade/jobs/" + jobId + "/events");
            assertEquals(403, jobEventsBlocked.status, jobEventsBlocked.body());
            assertTrue(jobEventsBlocked.body().contains("Two-factor"), jobEventsBlocked.body());

            var uploadBlocked = TestSupport.request(blade.port(), "POST", "/api/blade/files",
                    Map.of("Cookie", adminCookie, "Sec-Fetch-Site", "same-origin",
                            "Content-Type", "text/plain", "X-Filename", "note.txt"),
                    "hello".getBytes(StandardCharsets.UTF_8));
            assertEquals(403, uploadBlocked.status, uploadBlocked.body());
            assertTrue(uploadBlocked.body().contains("Two-factor"), uploadBlocked.body());

            var presignBlocked = post(blade.port(), adminCookie, "/api/blade/files/presign",
                    "{\"name\":\"clip.mp4\",\"type\":\"video/mp4\",\"size\":128}", "");
            assertEquals(403, presignBlocked.status, presignBlocked.body());
            assertTrue(presignBlocked.body().contains("Two-factor"), presignBlocked.body());

            // Enroll TOTP 2FA for admin
            var setup = post(blade.port(), adminCookie, "/api/blade/setup2fa", "{}", "");
            assertEquals(200, setup.status, setup.body());
            var secret = TestSupport.Json.asString(setup.jsonObject().get("secret"));
            var enable = post(blade.port(), adminCookie, "/api/blade/enable2fa",
                    "{\"code\":\"" + Server.totpCodeAt(secret, Instant.now()) + "\"}", "");
            assertEquals(200, enable.status, enable.body());

            // After enrolling 2FA, all previously blocked endpoints succeed
            assertEquals(200, get(blade.port(), adminCookie, "/api/blade/jobs/" + jobId).status);
            assertEquals(204, post(blade.port(), adminCookie, "/api/blade/jobs/" + jobId, "{\"answer\":true}", "").status);

            var uploadOk = TestSupport.request(blade.port(), "POST", "/api/blade/files",
                    Map.of("Cookie", adminCookie, "Sec-Fetch-Site", "same-origin",
                            "Content-Type", "text/plain", "X-Filename", "note.txt"),
                    "hello".getBytes(StandardCharsets.UTF_8));
            assertEquals(200, uploadOk.status, uploadOk.body());

            // Configure S3 settings so presign succeeds with 200 (proving 2FA gate passes)
            var saveS3 = post(blade.port(), adminCookie, "/api/blade/settings/blade",
                    "{\"version\":0,\"values\":{\"s3Endpoint\":\"http://127.0.0.1:9999\",\"s3Bucket\":\"b\",\"s3AccessKeyId\":\"ak\",\"s3SecretAccessKey\":\"sk\"}}", "");
            assertEquals(200, saveS3.status, saveS3.body());
            var presignOk = post(blade.port(), adminCookie, "/api/blade/files/presign",
                    "{\"name\":\"clip.mp4\",\"type\":\"video/mp4\",\"size\":128}", "");
            assertEquals(200, presignOk.status, presignOk.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void customLoginRedirectDirectPostLoginsViewAndAccountLinking() throws Exception {
        var db = Server.make().withoutAutoAdmin();
        try (var blade = db.run(new AuthApp(), new FakeOAuth(), new SmsCode())) {
            // Providers are auto-discovered with display label alongside name and hasPage
            var providers = get(blade.port(), null, "/api/blade/logins");
            assertEquals(200, providers.status);
            var list = TestSupport.Json.asArray(providers.jsonObject().get("logins"));
            assertTrue(list.stream().map(TestSupport.Json::asObject).anyMatch(m ->
                    "fakeoauth".equals(m.get("name")) && "FakeOAuth".equals(m.get("label")) && Boolean.TRUE.equals(m.get("hasPage"))), providers.body());
            assertTrue(list.stream().map(TestSupport.Json::asObject).anyMatch(m ->
                    "smscode".equals(m.get("name")) && "SmsCode".equals(m.get("label")) && Boolean.FALSE.equals(m.get("hasPage"))), providers.body());

            // Redirect flow: GET /api/blade/login/fakeoauth -> 302 with state
            var redirect = get(blade.port(), null, "/api/blade/login/fakeoauth");
            assertEquals(302, redirect.status, redirect.body());
            var loc = redirect.header("location");
            assertTrue(loc.startsWith("https://idp.example/auth?") && loc.contains("state="), loc);
            var state = loc.substring(loc.indexOf("state=") + 6);

            // Callback with valid state creates user and writes to logins view
            var browser = redirect.header("set-cookie").split(";", 2)[0];
            var cb = get(blade.port(), browser, "/api/blade/login/fakeoauth/callback?state=" + state + "&code=alice42", "Accept: application/json\r\n");
            assertEquals(200, cb.status, cb.body());
            var oauthCookie = extractCookie(cb);
            long oauthUserId = TestSupport.Json.asLong(cb.jsonObject().get("id"));

            // Replaying the same state fails!
            assertEquals(400, get(blade.port(), browser, "/api/blade/login/fakeoauth/callback?state=" + state + "&code=alice42").status);

            // Direct POST flow (no page): POST /api/blade/login/smscode
            var smsFail = post(blade.port(), null, "/api/blade/login/smscode", "{\"phone\":\"+15550001\",\"code\":\"000000\"}", "");
            assertEquals(400, smsFail.status);
            var smsOk = post(blade.port(), null, "/api/blade/login/smscode", "{\"phone\":\"+15550001\",\"code\":\"999999\"}", "");
            assertEquals(200, smsOk.status, smsOk.body());
            long smsUserId = TestSupport.Json.asLong(smsOk.jsonObject().get("id"));
            assertNotEquals(oauthUserId, smsUserId);

            // Signed-in user links a second Login provider (smscode) to their existing account
            var linked = post(blade.port(), oauthCookie, "/api/blade/login/smscode", "{\"phone\":\"+15559999\",\"code\":\"999999\"}", "");
            assertEquals(200, linked.status, linked.body());
            assertEquals(oauthUserId, TestSupport.Json.asLong(linked.jsonObject().get("id")));

            // Verify logins(user_id, login, login_id) SQL view reflects all entries
            var logins = get(blade.port(), null, "/api/authApp/allLogins").body();
            assertTrue(logins.contains("fakeoauth:ext-alice42:" + oauthUserId), logins);
            assertTrue(logins.contains("smscode:+15559999:" + oauthUserId), logins);
            assertTrue(logins.contains("smscode:+15550001:" + smsUserId), logins);
        } finally {
            db.drop();
        }
    }

    @Test
    void inviteCodePassesThroughThirdPartyOAuthLoginAndIsConsumedOnce() throws Exception {
        var db = Server.make().withoutAutoAdmin().env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = db.run(new AuthApp(), new FakeOAuth())) {
            // First local account becomes admin without needing an invite
            var adminCookie = extractCookie(post(blade.port(), null, "/api/blade/signup",
                    "{\"name\":\"Admin\",\"email\":\"admin@inv.test\",\"password\":\"admin-invite-pass-1\"}", ""));

            // Without invite: OAuth callback refuses new user creation
            var noInvStart = get(blade.port(), null, "/api/blade/login/fakeoauth");
            assertEquals(302, noInvStart.status);
            var noInvState = noInvStart.header("location").replaceFirst(".*state=", "");
            var noInvBrowser = noInvStart.header("set-cookie").split(";", 2)[0];
            assertEquals(400, get(blade.port(), noInvBrowser,
                    "/api/blade/login/fakeoauth/callback?state=" + noInvState + "&code=uninvited", "Accept: application/json\r\n").status);

            // Admin creates a one-time invite link
            var invToken = TestSupport.Json.asString(
                    post(blade.port(), adminCookie, "/api/blade/admin/invites", "{}", "").jsonObject().get("token"));

            // Invite passed on GET /api/blade/login/fakeoauth?invite=... survives the redirect and is redeemed on callback
            var invStart = get(blade.port(), null, "/api/blade/login/fakeoauth?invite=" + invToken);
            assertEquals(302, invStart.status, invStart.body());
            var invState = invStart.header("location").replaceFirst(".*state=", "");
            var invBrowser = invStart.header("set-cookie").split(";", 2)[0];
            // Note: callback has NO invite query param (external IdP only echoes code + state)
            var cb = get(blade.port(), invBrowser,
                    "/api/blade/login/fakeoauth/callback?state=" + invState + "&code=bob-invited", "Accept: application/json\r\n");
            assertEquals(200, cb.status, cb.body());
            assertEquals("User bob-invited", cb.jsonObject().get("name"));

            // Reusing the same invite code for another third-party signup fails
            var reuseStart = get(blade.port(), null, "/api/blade/login/fakeoauth?invite=" + invToken);
            var reuseState = reuseStart.header("location").replaceFirst(".*state=", "");
            var reuseBrowser = reuseStart.header("set-cookie").split(";", 2)[0];
            assertEquals(400, get(blade.port(), reuseBrowser,
                    "/api/blade/login/fakeoauth/callback?state=" + reuseState + "&code=charlie", "Accept: application/json\r\n").status);

            // Existing invited user can sign in again without an invite
            var againStart = get(blade.port(), null, "/api/blade/login/fakeoauth");
            var againState = againStart.header("location").replaceFirst(".*state=", "");
            var againBrowser = againStart.header("set-cookie").split(";", 2)[0];
            assertEquals(200, get(blade.port(), againBrowser,
                    "/api/blade/login/fakeoauth/callback?state=" + againState + "&code=bob-invited", "Accept: application/json\r\n").status);
        } finally {
            db.drop();
        }
    }

    @Test
    void oauthCallbackWith2faRedirectsToProductLoginWhenFrontendExistsAndBladeLoginOtherwise(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        // 1. Without frontend static files -> /blade/login?step=2fa
        var db1 = Server.make().withoutAutoAdmin();
        try (var blade = db1.run(new AuthApp(), new FakeOAuth())) {
            var r1 = get(blade.port(), null, "/api/blade/login/fakeoauth");
            var b1 = r1.header("set-cookie").split(";", 2)[0];
            var cb1 = get(blade.port(), b1, "/api/blade/login/fakeoauth/callback?state=" + r1.header("location").replaceFirst(".*state=", "") + "&code=u2fa", "Accept: application/json\r\n");
            assertEquals(200, cb1.status, cb1.body());
            var cookie = extractCookie(cb1);
            var secret = TestSupport.Json.asString(post(blade.port(), cookie, "/api/blade/setup2fa", "{}", "").jsonObject().get("secret"));
            assertEquals(200, post(blade.port(), cookie, "/api/blade/enable2fa",
                    "{\"code\":\"" + Server.totpCodeAt(secret, Instant.now()) + "\"}", "").status);

            // Second browser login via OAuth hits 2FA
            var r2 = get(blade.port(), null, "/api/blade/login/fakeoauth");
            var b2 = r2.header("set-cookie").split(";", 2)[0];
            var cb2 = get(blade.port(), b2, "/api/blade/login/fakeoauth/callback?state=" + r2.header("location").replaceFirst(".*state=", "") + "&code=u2fa");
            assertEquals(302, cb2.status, cb2.body());
            assertEquals("/blade/login?step=2fa", cb2.header("location"));
        } finally {
            db1.drop();
        }

        // 2. With frontend static files -> /login?requires2fa=1
        java.nio.file.Files.writeString(tempDir.resolve("index.html"), "<html>app</html>", StandardCharsets.UTF_8);
        System.setProperty("blade.web", tempDir.toString());
        var db2 = Server.make().withoutAutoAdmin();
        try (var blade = db2.run(new AuthApp(), new FakeOAuth())) {
            var r1 = get(blade.port(), null, "/api/blade/login/fakeoauth");
            var b1 = r1.header("set-cookie").split(";", 2)[0];
            var cb1 = get(blade.port(), b1, "/api/blade/login/fakeoauth/callback?state=" + r1.header("location").replaceFirst(".*state=", "") + "&code=u2fa", "Accept: application/json\r\n");
            assertEquals(200, cb1.status, cb1.body());
            var cookie = extractCookie(cb1);
            var secret = TestSupport.Json.asString(post(blade.port(), cookie, "/api/blade/setup2fa", "{}", "").jsonObject().get("secret"));
            assertEquals(200, post(blade.port(), cookie, "/api/blade/enable2fa",
                    "{\"code\":\"" + Server.totpCodeAt(secret, Instant.now()) + "\"}", "").status);

            var r2 = get(blade.port(), null, "/api/blade/login/fakeoauth");
            var b2 = r2.header("set-cookie").split(";", 2)[0];
            var cb2 = get(blade.port(), b2, "/api/blade/login/fakeoauth/callback?state=" + r2.header("location").replaceFirst(".*state=", "") + "&code=u2fa");
            assertEquals(302, cb2.status, cb2.body());
            assertEquals("/login?requires2fa=1", cb2.header("location"));
        } finally {
            System.clearProperty("blade.web");
            db2.drop();
        }
    }
}
