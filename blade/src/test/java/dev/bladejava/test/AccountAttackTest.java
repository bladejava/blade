package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Job;
import dev.bladejava.Login;
import dev.bladejava.Request;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Upload;
import dev.bladejava.Write;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ways to get into an account, or to keep its owner out, over real HTTP. */
class AccountAttackTest {
    private static final String PASSWORD = "correct-horse-battery";

    static class App {
        @Write(ANY_USER)
        String whoAmI(User me) { return me.name(); }

        @Write(ANY_USER)
        boolean wait(Job job, User me) { return job.ask("Go on?"); }

        @Write(ANY_USER)
        long size(Upload file) { return file.size(); }

        @Read(GUEST)
        long visit(User me) { return me.id(); }
    }

    /** Whoever has the phone gets in. */
    static class Phone implements Login {
        @Override
        public Person person(Request request) { return new Person(request.query("id"), "Phone"); }
    }

    static class Hub implements Login {
        @Override
        public Optional<String> page(String back, String state) { return Optional.of("https://hub.example/?state=" + state); }

        @Override
        public Person person(Request request) { return new Person(request.query("code"), "Hub " + request.query("code")); }
    }

    private Server database = Server.make().withoutAutoAdmin();

    @AfterEach
    void drop() {
        database.drop();
    }

    // ---- Tokens

    @Test
    void aTokenCallsActionsAndOpensNoOtherDoor() throws Exception {
        try (var blade = database.run(new App(), new Phone(), new Hub())) {
            var admin = cookie(signUp(blade, "Admin"));
            var token = "Authorization: Bearer " + post(blade, "/api/blade/createToken", own(admin), "{\"name\":\"agent\"}").jsonObject().get("token") + "\r\n";

            // The way in that was open: tie a phone of the thief to the account of the token.
            assertEquals(403, post(blade, "/api/blade/login/phone?id=thief", token, "{}").status);
            assertEquals(403, post(blade, "/api/%62lade/login/phone?id=thief", token, "{}").status);
            assertEquals(403, get(blade, "/api/blade/login/hub", token).status);
            assertEquals("Phone", post(blade, "/api/blade/login/phone?id=thief", "", "{}").jsonObject().get("name"), "the thief is nobody else");

            for (var path : List.of("me", "logins", "jobs", "questions", "tokens", "settings", "settings/audit", "admin/users", "admin/tables",
                    "admin/tables/x", "admin/actions", "admin/mail", "admin/errors", "login/hub/callback?state=x", "nothing")) {
                assertEquals(403, get(blade, "/api/blade/" + path, token).status, path);
            }
            for (var path : List.of("signup", "login", "login/2fa", "login/phone", "logout", "reset", "setup", "changeName", "changePassword",
                    "deleteAccount", "setup2fa", "enable2fa", "disable2fa", "createToken", "settings/blade", "admin/invites", "admin/users/1/roles",
                    "admin/users/1/block", "admin/users/1/reset", "errors", "jobs/1")) {
                assertEquals(403, post(blade, "/api/blade/" + path, token, "{}").status, path);
            }
            assertEquals(403, send(blade, "POST", "/api/blade/deleteToken", token, "").status);
            assertEquals(403, get(blade, "/openapi.json", token).status, "/openapi.json must reject API tokens");

            // What belongs to calling an action: the call, its file, and how its job goes on.
            assertEquals("\"Admin\"", post(blade, "/api/app/whoAmI", token, "{}").body());
            var file = send(blade, "POST", "/api/blade/files", token + "Content-Type: text/plain\r\n", "abc").jsonObject().get("id");
            assertEquals("3", post(blade, "/api/app/size", token, "{\"file\":\"" + file + "\"}").body());
            var job = post(blade, "/api/app/wait", token + "Idempotency-Key: a\r\n", "{}").jsonObject().get("job");
            assertEquals("asking", get(blade, "/api/blade/jobs/" + job, token).jsonObject().get("state"));
        }
    }

    // ---- Other ways to sign in

    @Test
    void aLoginThatAnotherBrowserBeganDoesNotEndInThisOne() throws Exception {
        try (var blade = database.run(new App(), new Phone(), new Hub())) {
            var thief = cookie(signUp(blade, "Thief"));
            var begun = get(blade, "/api/blade/login/hub", "Cookie: " + thief + "\r\n");
            var callback = "/api/blade/login/hub/callback?code=victim&state=" + begun.header("location").replaceFirst(".*state=", "");

            assertEquals(400, get(blade, callback, "").status, "the victim opens the link of the thief");
            // Begun by a guest, so only the browser keeps the victim from being signed in as the thief.
            var asGuest = get(blade, "/api/blade/login/hub", "").header("location").replaceFirst(".*state=", "");
            var own = cookie(get(blade, "/api/blade/login/hub", "")); // the victim began a login of their own once
            assertEquals(400, get(blade, "/api/blade/login/hub/callback?code=thief&state=" + asGuest, "Cookie: " + own + "\r\n").status,
                    "a browser of its own does not make the link of the thief work");
            var victim = cookie(signUp(blade, "Victim"));
            assertEquals(400, get(blade, callback, "Cookie: " + victim + "\r\n").status, "also when signed in");

            // The browser that began it, but signed in as somebody else by now.
            var browser = cookie(begun);
            assertEquals(400, get(blade, callback, "Cookie: " + victim + "; " + browser + "\r\n").status);

            var again = get(blade, "/api/blade/login/hub", "Cookie: " + thief + "; " + browser + "\r\n");
            assertEquals(302, get(blade, "/api/blade/login/hub/callback?code=thief&state=" + again.header("location").replaceFirst(".*state=", ""),
                    "Cookie: " + thief + "; " + browser + "\r\n").status, "the same browser and user");
        }
    }

    @Test
    void twoTabsOfOneBrowserCanBothSignIn() throws Exception {
        try (var blade = database.run(new App(), new Hub())) {
            var first = get(blade, "/api/blade/login/hub", "");
            var browser = "Cookie: " + cookie(first) + "\r\n";
            var second = get(blade, "/api/blade/login/hub", browser);
            for (var tab : List.of(first, second)) {
                assertEquals(302, get(blade, "/api/blade/login/hub/callback?code=a&state=" + tab.header("location").replaceFirst(".*state=", ""), browser).status);
            }
        }
    }

    @Test
    void aLoginWithAPageTakesNoPostAndLinkingByPostNeedsOurOwnPage() throws Exception {
        try (var blade = database.run(new App(), new Phone(), new Hub())) {
            var ann = cookie(signUp(blade, "Ann"));
            assertEquals(405, post(blade, "/api/blade/login/hub?code=a", "", "{}").status);
            assertEquals(405, post(blade, "/api/blade/login/hub?code=a", own(ann), "{}").status);

            for (var from : List.of("", "Sec-Fetch-Site: cross-site\r\n", "Sec-Fetch-Site: same-site\r\n", "Sec-Fetch-Site: none\r\n", "Origin: https://evil.example\r\n")) {
                assertEquals(403, post(blade, "/api/blade/login/phone?id=1", "Cookie: " + ann + "\r\n" + from, "{}").status, from);
            }
            assertEquals("Ann", post(blade, "/api/blade/login/phone?id=1", own(ann), "{}").jsonObject().get("name"));
        }
    }

    // ---- Passwords

    @Test
    void wrongPasswordsOfOthersSlowTheOwnerDownAndDoNotKeepThemOut() throws Exception {
        try (var blade = database.run(new App())) {
            signUp(blade, "Ann");
            for (int i = 0; i < 6; i++) assertEquals(401, logIn(blade, "ann", "wrong-password-" + i).status);
            var start = Instant.now();
            assertEquals(200, logIn(blade, "ann", PASSWORD).status);
            assertTrue(Duration.between(start, Instant.now()).toMillis() >= 2000, "slower after many wrong ones");
            start = Instant.now();
            assertEquals(200, logIn(blade, "ann", PASSWORD).status);
            assertTrue(Duration.between(start, Instant.now()).toMillis() < 2000, "a right one ends that");
        }
    }

    @Test
    void oneAddressGetsSixtyTriesAnHourForOneAccountAndOthersStillGetIn() throws Exception {
        database.proxies(1);
        try (var blade = database.run(new App())) {
            signUp(blade, "Ann");
            database.sql("insert into blade_limit(action, who, since, count) select 'blade/login/account', 'ip:203.0.113.9 ' || "
                    + "encode(sha256('ann@ex.com'), 'hex'), date_trunc('hour', now()), 60");
            var body = "{\"email\":\"ann@ex.com\",\"password\":\"" + PASSWORD + "\"}";
            assertEquals(429, post(blade, "/api/blade/login", "X-Forwarded-For: 203.0.113.9\r\n", body).status);
            assertEquals(200, post(blade, "/api/blade/login", "X-Forwarded-For: 203.0.113.10\r\n", body).status);
        }
    }

    @Test
    void aLoginDoesNotTellWhetherAnAccountIsThere() throws Exception {
        try (var blade = database.run(new App())) {
            var admin = cookie(signUp(blade, "Admin"));
            long bob = TestSupport.Json.asLong(signUp(blade, "Bob").jsonObject().get("id"));
            assertEquals(204, post(blade, "/api/blade/admin/users/" + bob + "/block", own(admin), "{\"blocked\":true}").status);
            assertEquals(401, logIn(blade, "bob", "wrong-password-1").status, "that he is blocked is for him alone");
            assertEquals(403, logIn(blade, "bob", PASSWORD).status);

            var there = new ArrayList<Long>();
            var missing = new ArrayList<Long>();
            for (int i = 0; i < 2; i++) { // before the third wrong one, which makes both slower
                there.add(millis(() -> logIn(blade, "admin", "wrong-password-1")));
                missing.add(millis(() -> logIn(blade, "nobody", "wrong-password-1")));
            }
            assertTrue(Collections.min(missing) > Collections.min(there) / 3, "as much work for an address that is not there: " + missing + " and " + there);
        }
    }

    @Test
    void passwordVerificationDoesNotHoldDatabaseConnections() throws Exception {
        try (var blade = database.run(new App())) {
            signUp(blade, "Ann");
            // Fire 40 concurrent password logins (2.5x HikariCP pool size 16) so >= 16 remain in PBKDF2 even on 2-vCPU CI.
            int callers = 40;
            var started = new java.util.concurrent.CountDownLatch(callers);
            var done = new java.util.concurrent.CountDownLatch(callers);
            for (int i = 0; i < callers; i++) {
                int idx = i;
                Thread.ofVirtual().start(() -> {
                    started.countDown();
                    try {
                        logIn(blade, "user" + idx, "wrong-password-123");
                    } catch (Exception ignored) {
                    } finally {
                        done.countDown();
                    }
                });
            }
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS));
            Thread.sleep(40); // let concurrent logins enter PBKDF2 600k
            // If PBKDF2 holds HikariCP connections, all 16 connections are pinned and /health stalls until PBKDF2 finishes.
            long healthMs = millis(() -> assertEquals(200, get(blade, "/health", "").status));
            long stillInFlight = done.getCount();
            // Pool size is 16: /health (which queries Postgres) completing while >= 16 logins are still in PBKDF2
            // mathematically proves PBKDF2 is not holding DB connections, even when 2-vCPU CI runners saturate CPU carriers.
            assertTrue(stillInFlight >= 16,
                    "GET /health should succeed while >= 16 logins are still in PBKDF2 (pool size 16), remaining=" + stillInFlight + ", took " + healthMs + "ms");
            assertTrue(done.await(30, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    @Test
    void manyPasswordsAtOnceLeaveRoomForHealth() throws Exception {
        database.proxies(1);
        try (var blade = database.run(new App())) {
            int callers = 3 * Runtime.getRuntime().availableProcessors() + 3; // more than the carrier threads of virtual threads
            var done = new java.util.concurrent.CountDownLatch(callers);
            var statuses = new java.util.concurrent.ConcurrentLinkedQueue<Integer>();
            for (int i = 0; i < callers; i++) {
                var from = "X-Forwarded-For: 198.51.100." + (i % 250) + "\r\n";
                var body = "{\"email\":\"nobody" + i + "@ex.com\",\"password\":\"wrong-password-123\"}";
                Thread.ofVirtual().start(() -> {
                    try {
                        statuses.add(post(blade, "/api/blade/login", from, body).status);
                    } catch (Exception e) {
                        statuses.add(-1);
                    } finally {
                        done.countDown();
                    }
                });
            }
            Thread.sleep(150); // they are all hashing now, or waiting for their turn
            long healthMs = millis(() -> assertEquals(200, get(blade, "/health", "").status));
            assertTrue(done.getCount() > 0, "the logins were still running");
            assertTrue(healthMs < 200, "/health took " + healthMs + " ms while " + done.getCount() + " logins ran");
            assertTrue(done.await(60, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(java.util.Collections.nCopies(callers, 401), List.copyOf(statuses), "they waited for their turn, none failed");
        }
    }

    @Test
    void signUpsThatFailCountToo() throws Exception {
        try (var blade = database.run(new App())) {
            signUp(blade, "Ann");
            for (int i = 0; i < 9; i++) assertEquals(400, signUp(blade, "Ann").status, "taken");
            assertEquals(429, signUp(blade, "Ann").status, "ten an hour, whatever came of them");
        }
    }

    @Test
    void wrongCodesCountWhenTwoFactorIsTurnedOff() throws Exception {
        try (var blade = database.run(new App())) {
            var ann = cookie(signUp(blade, "Ann"));
            var secret = TestSupport.Json.asString(post(blade, "/api/blade/setup2fa", own(ann), "{}").jsonObject().get("secret"));
            assertEquals(200, post(blade, "/api/blade/enable2fa", own(ann), "{\"code\":\"" + Server.totpCodeAt(secret, Instant.now()) + "\"}").status);
            var guess = "{\"password\":\"" + PASSWORD + "\",\"code\":\"000000\"}";
            for (int i = 0; i < 5; i++) assertEquals(401, post(blade, "/api/blade/disable2fa", own(ann), guess).status);
            assertEquals(429, post(blade, "/api/blade/disable2fa", own(ann), guess).status);
        }
    }

    @Test
    void mcpAsksForTwoFactorLikeTheActionsDo() throws Exception {
        database.env(Map.of("BLADE_2FA", "all"));
        try (var blade = database.run(new App())) {
            var ann = cookie(signUp(blade, "Ann"));
            assertEquals(403, post(blade, "/api/app/whoAmI", own(ann), "{}").status);
            assertEquals(403, post(blade, "/mcp", own(ann), "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"app_whoAmI\"}}").status);
        }
    }

    // ---- Sessions and the first account

    @Test
    void aCookieLastsThirtyDaysFromItsLastUse() throws Exception {
        try (var blade = database.run(new App())) {
            var ann = cookie(signUp(blade, "Ann"));
            assertEquals(null, get(blade, "/api/blade/me", "Cookie: " + ann + "\r\n").header("set-cookie"), "not with each request");
            blade.advance(Duration.ofDays(20));
            var later = get(blade, "/api/blade/me", "Cookie: " + ann + "\r\n");
            assertTrue(String.valueOf(later.header("set-cookie")).startsWith(ann + ";") && later.header("set-cookie").contains("Max-Age=2592000"),
                    String.valueOf(later.header("set-cookie")));
            blade.advance(Duration.ofDays(20));
            assertEquals("\"Ann\"", post(blade, "/api/app/whoAmI", own(ann), "{}").body());

            var made = get(blade, "/api/app/visit", "");
            assertTrue(made.header("set-cookie").contains("Max-Age=34560000"), "a guest cannot sign in again");
            blade.advance(Duration.ofDays(2));
            assertTrue(get(blade, "/api/app/visit", "Cookie: " + cookie(made) + "\r\n").header("set-cookie").contains("Max-Age=34560000"));
        }
    }

    @Test
    void onYourOwnComputerTheFirstAccountNeedsNoInvite() throws Exception {
        database.env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = database.run(new App(), new Phone())) {
            assertEquals(true, signUp(blade, "Ann").jsonObject().get("admin"));
            assertEquals(400, signUp(blade, "Bob").status);
            assertEquals(400, post(blade, "/api/blade/login/phone?id=1", "", "{}").status);
        }
        database.drop();
        database = Server.make().withoutAutoAdmin().env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = database.run(new App(), new Phone())) {
            assertEquals(true, post(blade, "/api/blade/login/phone?id=1", "", "{}").jsonObject().get("admin"));
            assertEquals(400, signUp(blade, "Bob").status);
        }
        database.drop();
        database = Server.make().withoutAutoAdmin().online().env(Map.of("BLADE_SIGNUP", "invite"));
        try (var blade = database.run(new App())) {
            assertEquals(400, signUp(blade, "Ann").status, "online the link in the log makes the first admin");
        }
    }

    // ---- HTTP

    private static TestSupport.RawResponse signUp(Blade blade, String name) throws Exception {
        return post(blade, "/api/blade/signup", "", "{\"name\":\"" + name + "\",\"email\":\"" + name.toLowerCase() + "@ex.com\",\"password\":\"" + PASSWORD + "\"}");
    }

    private static TestSupport.RawResponse logIn(Blade blade, String name, String password) throws Exception {
        return post(blade, "/api/blade/login", "", "{\"email\":\"" + name + "@ex.com\",\"password\":\"" + password + "\"}");
    }

    private interface Try {
        void run() throws Exception;
    }

    private static long millis(Try work) throws Exception {
        long start = System.nanoTime();
        work.run();
        return (System.nanoTime() - start) / 1_000_000;
    }

    private static String own(String cookie) {
        return "Cookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\n";
    }

    private static String cookie(TestSupport.RawResponse response) {
        assertTrue(response.header("set-cookie") != null, response.status + " " + response.body());
        return response.header("set-cookie").split(";", 2)[0];
    }

    private static TestSupport.RawResponse get(Blade blade, String path, String headers) throws Exception {
        return send(blade, "GET", path, headers, "");
    }

    private static TestSupport.RawResponse post(Blade blade, String path, String headers, String json) throws Exception {
        return send(blade, "POST", path, headers + "Content-Type: application/json\r\n", json);
    }

    private static TestSupport.RawResponse send(Blade blade, String method, String path, String headers, String body) throws Exception {
        return TestSupport.rawExchange(blade.port(), (method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\n" + headers
                + "Content-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body).getBytes(StandardCharsets.UTF_8));
    }
}
