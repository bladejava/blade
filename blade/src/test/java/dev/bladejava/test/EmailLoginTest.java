package dev.bladejava.test;

import dev.bladejava.Db;
import dev.bladejava.OnSignUp;
import dev.bladejava.Read;
import dev.bladejava.User;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.run.Totp;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EmailLoginTest {

    private static final String SCHEMA = """
            create table wallet(
                owner bigint primary key references blade_user on delete cascade,
                credits int not null
            );
            """;

    private static final Pattern CODE_PATTERN = Pattern.compile("\\b(\\d{6})\\b");
    private static final Pattern MAGIC_PATTERN = Pattern.compile("\\?magic=([A-Za-z0-9_-]+)");

    static class App {
        @Read
        int balance(User me) {
            return Db.one(Integer.class, "select credits from wallet where owner = ?", me.id());
        }

        @Read
        String whoami(User me) {
            return me.email() + ":" + me.name() + ":" + me.admin();
        }

        @Read(EVERYONE)
        long walletCount() {
            return Db.one(Long.class, "select count(*) from wallet");
        }
    }

    static class StarterCreditsHook implements OnSignUp {
        @Override
        public void onSignUp(User user) {
            Db.run("insert into wallet(owner, credits) values(?, ?)", user.id(), 50);
        }
    }

    private record MailContent(String subject, String plain, String html) {}

    private static MailContent latestMail(String jdbc, String recipient) throws Exception {
        try (var conn = DriverManager.getConnection(jdbc);
             var ps = conn.prepareStatement("select subject, plain_body, html_body from blade_mail where recipient = ? order by id desc limit 1")) {
            ps.setString(1, recipient);
            try (var rs = ps.executeQuery()) {
                assertTrue(rs.next(), "Expected queued email for " + recipient);
                return new MailContent(rs.getString(1), rs.getString(2), rs.getString(3));
            }
        }
    }

    private static String extractCode(MailContent mail) {
        var m = CODE_PATTERN.matcher(mail.plain);
        assertTrue(m.find(), "Expected 6-digit code in mail: " + mail.plain);
        return m.group(1);
    }

    private static String extractMagicToken(MailContent mail) {
        var m = MAGIC_PATTERN.matcher(mail.plain);
        assertTrue(m.find(), "Expected magic token in mail: " + mail.plain);
        return m.group(1);
    }

    private static TestSupport.RawResponse postJson(int port, String path, String json) throws Exception {
        return postJson(port, null, path, json);
    }

    private static TestSupport.RawResponse postJson(int port, String cookie, String path, String json) throws Exception {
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

    private static TestSupport.RawResponse getWithBearer(int port, String token, String path) throws Exception {
        var sb = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        if (token != null) sb.append("Authorization: Bearer ").append(token).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    @Test
    void emailOtpSignsUpNewUserWithOnSignUpHookAndReturningUserSignsInWithMagicLink() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new App(), new StarterCreditsHook())) {
            // 1. Request email code -> returns only {"sent":true} (no plaintext code/token)
            var req1 = postJson(blade.port(), "/api/blade/login/email",
                    "{\"email\":\"alice@example.com\",\"name\":\"Alice\"}");
            assertEquals(200, req1.status, req1.body());
            assertEquals(true, req1.jsonObject().get("sent"));
            assertNull(req1.jsonObject().get("code"));
            assertNull(req1.jsonObject().get("token"));

            var mail1 = latestMail(db.jdbc(), "alice@example.com");
            var code1 = extractCode(mail1);
            var magic1 = extractMagicToken(mail1);
            assertTrue(mail1.html.contains("/blade/login?magic=" + magic1), mail1.html);

            // GET on /api/blade/login/email/verify MUST be refused (405) to defeat mail scanner prefetching
            var getVerify = TestSupport.rawExchange(blade.port(),
                    "GET /api/blade/login/email/verify?token=" + magic1 + " HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n");
            assertEquals(405, getVerify.status, getVerify.body());

            // 2. Verify 6-digit code -> creates new verified passwordless user, runs OnSignUp, sets session
            var verify1 = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"alice@example.com\",\"code\":\"" + code1 + "\"}");
            assertEquals(200, verify1.status, verify1.body());
            assertNotNull(verify1.header("set-cookie"));
            var token1 = TestSupport.Json.asString(verify1.jsonObject().get("token"));
            assertEquals("alice@example.com", verify1.jsonObject().get("email"));
            assertEquals("Alice", verify1.jsonObject().get("name"));
            assertEquals(true, verify1.jsonObject().get("admin")); // first local user becomes admin

            assertEquals("50", getWithBearer(blade.port(), token1, "/api/app/balance").body());
            assertEquals("\"alice@example.com:Alice:true\"", getWithBearer(blade.port(), token1, "/api/app/whoami").body());

            // Check DB: password_hash is NULL, email_verified = true, email_verified_at IS NOT NULL
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select password_hash, email_verified, email_verified_at from blade_user where email = 'alice@example.com'")) {
                assertTrue(rs.next());
                assertNull(rs.getString(1));
                assertTrue(rs.getBoolean(2));
                assertNotNull(rs.getTimestamp(3));
            }

            // Replaying either code1 or magic1 from the already-consumed row MUST fail (401)
            assertEquals(401, postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"alice@example.com\",\"code\":\"" + code1 + "\"}").status);
            assertEquals(401, postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"token\":\"" + magic1 + "\"}").status);

            // 3. Returning user signs in via Magic Link (does NOT re-run OnSignUp)
            var req2 = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"alice@example.com\"}");
            assertEquals(200, req2.status, req2.body());
            var magic2 = extractMagicToken(latestMail(db.jdbc(), "alice@example.com"));

            var verify2 = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"token\":\"" + magic2 + "\"}");
            assertEquals(200, verify2.status, verify2.body());
            var token2 = TestSupport.Json.asString(verify2.jsonObject().get("token"));
            assertEquals("50", getWithBearer(blade.port(), token2, "/api/app/balance").body());
            assertEquals("1", getWithBearer(blade.port(), null, "/api/app/walletCount").body());

            // Replaying magic2 MUST fail (401)
            assertEquals(401, postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"token\":\"" + magic2 + "\"}").status);
        } finally {
            db.drop();
        }
    }

    /** Moves the test clock just past the next full hour, so hourly windows cannot roll over mid-test. */
    private static void startOfHour(dev.bladejava.Blade blade, String jdbc) throws Exception {
        try (var conn = DriverManager.getConnection(jdbc);
             var st = conn.createStatement();
             var rs = st.executeQuery("select extract(epoch from date_trunc('hour', now()) + interval '1 hour' - now())")) {
            assertTrue(rs.next());
            blade.advance(Duration.ofMillis((long) (rs.getDouble(1) * 1000) + 1000));
        }
    }

    private static int verifyCode(int port, String email, String code) throws Exception {
        return postJson(port, "/api/blade/login/email/verify", "{\"email\":\"" + email + "\",\"code\":\"" + code + "\"}").status;
    }

    private static int verifyLink(int port, String token) throws Exception {
        return postJson(port, "/api/blade/login/email/verify", "{\"token\":\"" + token + "\"}").status;
    }

    private static String other(String code) {
        return code.equals("000000") ? "111111" : "000000";
    }

    @Test
    void fiveWrongAttemptsInvalidateCodeButNotLinkAndExpiredOrSupersededCodesAreRejected() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            startOfHour(blade, db.jdbc());
            // 1. Five wrong guesses invalidate the code even if attempt #6 is right, but its Magic Link still works
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"brute@example.com\"}").status);
            var rightCode = extractCode(latestMail(db.jdbc(), "brute@example.com"));
            var rightMagic = extractMagicToken(latestMail(db.jdbc(), "brute@example.com"));
            for (int i = 0; i < 5; i++) {
                assertEquals(401, verifyCode(blade.port(), "brute@example.com", other(rightCode)), "Attempt " + (i + 1) + " must fail with 401");
            }
            assertEquals(401, verifyCode(blade.port(), "brute@example.com", rightCode));
            assertEquals(200, verifyLink(blade.port(), rightMagic));
            assertEquals(401, verifyLink(blade.port(), rightMagic));

            // 2. A new code retires the older code, but the older Magic Link keeps working (and only once)
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"replace@example.com\"}").status);
            var oldMail = latestMail(db.jdbc(), "replace@example.com");
            var oldCode = extractCode(oldMail);
            var oldMagic = extractMagicToken(oldMail);
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"replace@example.com\"}").status);
            var newCode = extractCode(latestMail(db.jdbc(), "replace@example.com"));

            assertEquals(401, verifyCode(blade.port(), "replace@example.com", oldCode));
            assertEquals(200, verifyCode(blade.port(), "replace@example.com", newCode));
            assertEquals(200, verifyLink(blade.port(), oldMagic));
            assertEquals(401, verifyLink(blade.port(), oldMagic));

            // 3. Killing the newest code with 5 wrong guesses never revives an older code; both links still work once
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"revive@example.com\"}").status);
            var mail1 = latestMail(db.jdbc(), "revive@example.com");
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"revive@example.com\"}").status);
            var mail2 = latestMail(db.jdbc(), "revive@example.com");
            var code1 = extractCode(mail1);
            var code2 = extractCode(mail2);
            for (int i = 0; i < 5; i++) {
                assertEquals(401, verifyCode(blade.port(), "revive@example.com", other(code2)));
            }
            assertEquals(401, verifyCode(blade.port(), "revive@example.com", code2));
            assertEquals(401, verifyCode(blade.port(), "revive@example.com", code1));
            assertEquals(200, verifyLink(blade.port(), extractMagicToken(mail1)));
            assertEquals(401, verifyLink(blade.port(), extractMagicToken(mail1)));
            assertEquals(200, verifyLink(blade.port(), extractMagicToken(mail2)));
            assertEquals(401, verifyLink(blade.port(), extractMagicToken(mail2)));

            // 4. Expired code and Magic Link (after 11 minutes) are rejected with 401
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"expire@example.com\"}").status);
            var expMail = latestMail(db.jdbc(), "expire@example.com");
            blade.advance(Duration.ofMinutes(11));
            assertEquals(401, verifyCode(blade.port(), "expire@example.com", extractCode(expMail)));
            assertEquals(401, verifyLink(blade.port(), extractMagicToken(expMail)));
        } finally {
            db.drop();
        }
    }

    @Test
    void tenWrongCodesPerAddressPerHourRefuseEveryCodeButNotTheMagicLink() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            startOfHour(blade, db.jdbc());
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"target@example.com\"}").status);
            var first = extractCode(latestMail(db.jdbc(), "target@example.com"));
            for (int i = 0; i < 5; i++) assertEquals(401, verifyCode(blade.port(), "target@example.com", other(first)));
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"target@example.com\"}").status);
            var second = extractCode(latestMail(db.jdbc(), "target@example.com"));
            for (int i = 0; i < 5; i++) assertEquals(401, verifyCode(blade.port(), "target@example.com", other(second)));

            // 11th: a fresh, right code is still refused for this address within the hour
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"target@example.com\"}").status);
            var mail = latestMail(db.jdbc(), "target@example.com");
            var refused = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"target@example.com\",\"code\":\"" + extractCode(mail) + "\"}");
            assertEquals(429, refused.status, refused.body());
            assertEquals("rate_limited", TestSupport.Json.asString(refused.jsonObject().get("code")));

            // Another address is unaffected, and the real owner still signs in with the Magic Link
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"bystander@example.com\"}").status);
            assertEquals(200, verifyCode(blade.port(), "bystander@example.com", extractCode(latestMail(db.jdbc(), "bystander@example.com"))));
            assertEquals(200, verifyLink(blade.port(), extractMagicToken(mail)));

            // A successful sign-in clears the count: codes work again
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"target@example.com\"}").status);
            assertEquals(200, verifyCode(blade.port(), "target@example.com", extractCode(latestMail(db.jdbc(), "target@example.com"))));
        } finally {
            db.drop();
        }
    }

    @Test
    void rateLimitAndBlockedDomainsAreEnforced() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin()
                .env(Map.of("BLADE_BLOCKED_EMAIL_DOMAINS", "mailinator.com, tempmail.org"));
        try (var blade = db.run(new App())) {
            // Disposable domain rejected with 400
            var disposable = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"bot@sub.mailinator.com\"}");
            assertEquals(400, disposable.status, disposable.body());
            assertEquals("email", TestSupport.Json.asString(disposable.jsonObject().get("field")));

            // One address gets at most 5 codes an hour: the 6th, half an hour later, is still refused
            startOfHour(blade, db.jdbc());
            for (int i = 0; i < 5; i++) {
                var ok = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"flood@example.com\"}");
                assertEquals(200, ok.status, "Request " + (i + 1) + " should succeed: " + ok.body());
            }
            blade.advance(Duration.ofMinutes(30));
            var limited = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"flood@example.com\"}");
            assertEquals(429, limited.status, limited.body());
            assertEquals("rate_limited", TestSupport.Json.asString(limited.jsonObject().get("code")));
        } finally {
            db.drop();
        }
    }

    @Test
    void closedAndInviteSignupModesBlockNewAccountsWhileAllowingExistingUsers() throws Exception {
        // 1) Closed mode
        var closedDb = Server.make(SCHEMA).online().withoutAutoAdmin().env(Map.of("BLADE_SIGNUP", "closed"));
        try (var blade = closedDb.run(new App())) {
            // Create first admin via setup token
            var firstAdmin = Server.firstAdminToken(blade).orElseThrow();
            var setup = postJson(blade.port(), "/api/blade/setup",
                    "{\"token\":\"" + firstAdmin + "\",\"name\":\"Admin\",\"email\":\"admin@company.test\",\"password\":\"admin-pass-12345\"}");
            assertEquals(200, setup.status, setup.body());

            // Stranger cannot request email code in closed mode -> 403
            var stranger = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"newbie@company.test\"}");
            assertEquals(403, stranger.status, stranger.body());

            // Existing user CAN request & verify email code even in closed mode
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"admin@company.test\"}").status);
            var code = extractCode(latestMail(closedDb.jdbc(), "admin@company.test"));
            var verified = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"admin@company.test\",\"code\":\"" + code + "\"}");
            assertEquals(200, verified.status, verified.body());
        } finally {
            closedDb.drop();
        }

        // 2) Invite mode
        var inviteDb = Server.make(SCHEMA).online().withoutAutoAdmin().env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = inviteDb.run(new App())) {
            var firstAdmin = Server.firstAdminToken(blade).orElseThrow();
            var setup = postJson(blade.port(), "/api/blade/setup",
                    "{\"token\":\"" + firstAdmin + "\",\"name\":\"Admin\",\"email\":\"admin@company.test\",\"password\":\"admin-pass-12345\"}");
            assertEquals(200, setup.status, setup.body());
            var adminCookie = setup.header("set-cookie").split(";", 2)[0];

            // New user without invite is rejected (400)
            var noInvite = postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"invited@company.test\"}");
            assertEquals(400, noInvite.status, noInvite.body());

            // Create invite link as admin
            var invRes = postJson(blade.port(), adminCookie, "/api/blade/admin/invites", "{}");
            assertEquals(200, invRes.status, invRes.body());
            var inviteToken = TestSupport.Json.asString(invRes.jsonObject().get("token"));

            // New user with valid invite succeeds
            var withInvite = postJson(blade.port(), "/api/blade/login/email",
                    "{\"email\":\"invited@company.test\",\"name\":\"Invited\",\"invite\":\"" + inviteToken + "\"}");
            assertEquals(200, withInvite.status, withInvite.body());
            var invCode = extractCode(latestMail(inviteDb.jdbc(), "invited@company.test"));
            var verifyInv = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"invited@company.test\",\"code\":\"" + invCode + "\"}");
            assertEquals(200, verifyInv.status, verifyInv.body());
            assertEquals("Invited", verifyInv.jsonObject().get("name"));

            // Invite is now consumed: another stranger cannot reuse it
            var reuseInv = postJson(blade.port(), "/api/blade/login/email",
                    "{\"email\":\"other@company.test\",\"invite\":\"" + inviteToken + "\"}");
            assertEquals(400, reuseInv.status, reuseInv.body());

            // Existing user can log in without an invite
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"invited@company.test\"}").status);
            var existingMagic = extractMagicToken(latestMail(inviteDb.jdbc(), "invited@company.test"));
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"token\":\"" + existingMagic + "\"}").status);
        } finally {
            inviteDb.drop();
        }
    }

    @Test
    void emailLoginEnforcesTotpTwoFactorForVerifiedAccounts() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            // Sign up via verified email login, then enable TOTP 2FA
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email",
                    "{\"email\":\"bob@example.com\",\"name\":\"Bob\"}").status);
            var signupOtp = extractCode(latestMail(db.jdbc(), "bob@example.com"));
            var signup = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"bob@example.com\",\"code\":\"" + signupOtp + "\"}");
            assertEquals(200, signup.status, signup.body());
            var cookie = signup.header("set-cookie").split(";", 2)[0];

            var setup2fa = postJson(blade.port(), cookie, "/api/blade/setup2fa", "{}");
            assertEquals(200, setup2fa.status, setup2fa.body());
            var totpSecret = TestSupport.Json.asString(setup2fa.jsonObject().get("secret"));
            var enableCode = Totp.codeAt(totpSecret, Instant.now());
            var enabled = postJson(blade.port(), cookie, "/api/blade/enable2fa", "{\"code\":\"" + enableCode + "\"}");
            assertEquals(200, enabled.status, enabled.body());

            // Advance 35s so next TOTP step is fresh
            blade.advance(Duration.ofSeconds(35));

            // Request & verify email code for verified Bob -> must return requires2fa=true and pending session
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"bob@example.com\"}").status);
            var emailOtp = extractCode(latestMail(db.jdbc(), "bob@example.com"));
            var emailRes = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"bob@example.com\",\"code\":\"" + emailOtp + "\"}");
            assertEquals(200, emailRes.status, emailRes.body());
            assertEquals(true, emailRes.jsonObject().get("requires2fa"));
            var pendingToken = TestSupport.Json.asString(emailRes.jsonObject().get("token"));
            var pendingCookie = emailRes.header("set-cookie").split(";", 2)[0];

            // Pending-2FA session cannot call authenticated actions yet
            assertEquals(401, getWithBearer(blade.port(), pendingToken, "/api/app/whoami").status);

            // Complete /api/blade/login/2fa using TOTP code
            var secondFactorCode = Totp.codeAt(totpSecret, Instant.now().plusSeconds(35));
            var finish2fa = postJson(blade.port(), pendingCookie, "/api/blade/login/2fa",
                    "{\"code\":\"" + secondFactorCode + "\"}");
            assertEquals(200, finish2fa.status, finish2fa.body());

            // Session is now fully authenticated AND email_verified_at is populated!
            assertEquals("\"bob@example.com:Bob:true\"", getWithBearer(blade.port(), pendingToken, "/api/app/whoami").body());
            try (var conn = DriverManager.getConnection(db.jdbc());
                 var st = conn.createStatement();
                 var rs = st.executeQuery("select email_verified, email_verified_at from blade_user where email = 'bob@example.com'")) {
                assertTrue(rs.next());
                assertTrue(rs.getBoolean(1));
                assertNotNull(rs.getTimestamp(2));
            }
        } finally {
            db.drop();
        }
    }

    @Test
    void preRegisteredUnverifiedAccountCredentialsAreWipedOnFirstEmailVerification() throws Exception {
        var db = Server.make(SCHEMA).withoutAutoAdmin();
        try (var blade = db.run(new App())) {
            // 1. Attacker pre-registers victim@example.com with a password, creates an API token, and enrolls TOTP 2FA
            var signup = postJson(blade.port(), "/api/blade/signup",
                    "{\"name\":\"Squatter\",\"email\":\"victim@example.com\",\"password\":\"attacker-pass-123\"}");
            assertEquals(200, signup.status, signup.body());
            var attackerCookie = signup.header("set-cookie").split(";", 2)[0];
            var attackerSessionToken = TestSupport.Json.asString(signup.jsonObject().get("token"));

            var tokenRes = postJson(blade.port(), attackerCookie, "/api/blade/createToken", "{\"name\":\"backdoor\"}");
            assertEquals(200, tokenRes.status, tokenRes.body());
            var attackerApiToken = TestSupport.Json.asString(tokenRes.jsonObject().get("token"));

            var setup2fa = postJson(blade.port(), attackerCookie, "/api/blade/setup2fa", "{}");
            assertEquals(200, setup2fa.status, setup2fa.body());
            var attackerTotp = TestSupport.Json.asString(setup2fa.jsonObject().get("secret"));
            var enable2fa = postJson(blade.port(), attackerCookie, "/api/blade/enable2fa",
                    "{\"code\":\"" + Totp.codeAt(attackerTotp, Instant.now()) + "\"}");
            assertEquals(200, enable2fa.status, enable2fa.body());

            // 2. Real owner proves inbox ownership via email OTP
            assertEquals(200, postJson(blade.port(), "/api/blade/login/email", "{\"email\":\"victim@example.com\"}").status);
            var victimOtp = extractCode(latestMail(db.jdbc(), "victim@example.com"));
            var victimLogin = postJson(blade.port(), "/api/blade/login/email/verify",
                    "{\"email\":\"victim@example.com\",\"code\":\"" + victimOtp + "\"}");
            assertEquals(200, victimLogin.status, victimLogin.body());
            // Attacker's TOTP must NOT lock out the real email owner
            assertFalse(Boolean.TRUE.equals(victimLogin.jsonObject().get("requires2fa")));
            assertEquals(false, victimLogin.jsonObject().get("totpEnabled"));
            var victimToken = TestSupport.Json.asString(victimLogin.jsonObject().get("token"));
            assertEquals(200, getWithBearer(blade.port(), victimToken, "/api/app/whoami").status);

            // 3. Every credential created by the pre-registration attacker is now dead
            assertEquals(401, getWithBearer(blade.port(), attackerSessionToken, "/api/app/whoami").status);
            assertEquals(401, getWithBearer(blade.port(), attackerApiToken, "/api/app/whoami").status);
            var attackerPwLogin = postJson(blade.port(), "/api/blade/login",
                    "{\"email\":\"victim@example.com\",\"password\":\"attacker-pass-123\"}");
            assertEquals(401, attackerPwLogin.status, attackerPwLogin.body());
        } finally {
            db.drop();
        }
    }
}
