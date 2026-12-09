package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Model;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Secret;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.net.http.HttpRequest;
import java.time.Duration;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static dev.bladejava.Who.GUEST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Who may call what, and who sees and answers which job. */
class AccessTest {
    static class App {
        @Read(EVERYONE)
        int open() { return 1; }

        @Read(ANY_USER)
        int members() { return 2; }

        @Read(ADMIN)
        int admins() { return 3; }

        @Read
        String me(User me) { return me.id() + " " + me.name() + " " + me.email() + " " + me.admin(); }

        @Write
        String trip(Job job, User me) {
            if (!job.ask(me.id(), "Ready, " + me.name() + "?")) return "stays";
            return job.ask("May " + me.name() + " go?") ? "goes" : "waits";
        }

        @Write(EVERYONE)
        void paid(Request request) {
            if (!request.header("Signature").equals(request.hmac(new Secret("secret"), request.body()))) throw new Problem("The signature is wrong");
            Db.run("insert into payment values(?)", request.body());
        }

        @Read(EVERYONE)
        int payments() { return Db.one(int.class, "select count(*)::int from payment"); }
    }

    private static Blade start() {
        return Server.make("create table payment(text text not null)").startAndDrop(new App());
    }

    @Test
    void eachActionIsForThoseItNames() {
        try (var blade = start()) { // signs in an admin first
            var nobody = new Client(blade.port(), "");
            var bob = Client.of(blade, "Bob");
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            assertEquals("1", nobody.get("/api/app/open").body());
            assertEquals(401, nobody.get("/api/app/members").status());
            assertEquals(401, nobody.get("/api/app/me").status());
            assertEquals(401, nobody.get("/api/app/admins").status());
            assertEquals(401, nobody.get("/api/blade/jobs").status());
            assertEquals(401, new Client(blade.port(), "made-up").get("/api/app/open").status());
            assertEquals("2", bob.get("/api/app/members").body());
            assertEquals("\"2 Bob bob@example.com false\"", bob.get("/api/app/me").body());
            assertEquals(403, bob.get("/api/app/admins").status());
            assertEquals("3", admin.get("/api/app/admins").body());
            assertTrue(nobody.post("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body().contains("\"app_open\""));
            assertFalse(nobody.post("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body().contains("\"app_members\""));
            assertFalse(admin.post("/mcp", "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}").body().contains("\"app_paid\""));
        }
    }

    @Test
    void aQuestionForAUserIsTheirsAloneAndOthersDoNotSeeTheJob() {
        try (var blade = start()) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            var bob = Client.of(blade, "Bob");
            var cid = Client.of(blade, "Cid");
            assertEquals("{\"job\":1,\"state\":\"asking\"}", bob.post("/api/app/trip", "{}", "a").body());
            assertEquals(202, cid.post("/api/app/trip", "{}", "a").status(), "keys are separate for each user");

            assertEquals("{\"questions\":[{\"job\":1,\"action\":\"app.trip\",\"question\":\"Ready, Bob?\"}]}", bob.get("/api/blade/questions").body());
            assertEquals("{\"questions\":[]}", admin.get("/api/blade/questions").body());
            assertEquals(404, cid.get("/api/blade/jobs/1").status());
            assertEquals(404, cid.post("/api/blade/jobs/1", "{\"answer\":true}").status());
            assertEquals(404, admin.post("/api/blade/jobs/1", "{\"answer\":true}").status());
            assertEquals(404, cid.post("/api/blade/jobs/1", "{\"stop\":true}").status());
            assertEquals(404, bob.post("/api/blade/jobs/1", "{\"retry\":true}").status());
            assertEquals(204, bob.post("/api/blade/jobs/1", "{\"answer\":true}").status());

            while (!admin.get("/api/blade/questions").body().contains("May Bob go?")) Thread.onSpinWait();
            assertEquals(404, bob.post("/api/blade/jobs/1", "{\"answer\":true}").status());
            assertEquals(204, admin.post("/api/blade/jobs/1", "{\"answer\":true}").status());
            while (bob.post("/api/app/trip", "{}", "a").status() == 202) Thread.onSpinWait();
            assertEquals("\"goes\"", bob.post("/api/app/trip", "{}", "a").body());
        }
    }

    @Test
    void aWebhookTakesAnyRequestAndChecksItsSignature() {
        try (var blade = start()) {
            var request = new Client(blade.port(), "").request("/api/app/paid").setHeader("Content-Type", "text/plain").header("Origin", "https://stripe.example")
                    .POST(HttpRequest.BodyPublishers.ofString("paid: 7"));
            assertEquals(new Client.Reply(400, "{\"error\":\"The header Signature is missing\",\"code\":\"invalid\"}"), Client.send(request));
            assertEquals(400, Client.send(request.copy().header("Signature", "00")).status());
            // printf 'paid: 7' | openssl dgst -sha256 -hmac secret
            assertEquals(204, Client.send(request.copy().header("Signature", "3b0d6678c67ae59304694748a2c01d708a113760693654e4f7a997b1bc04abb4")).status());
            assertEquals("1", new Client(blade.port(), "").get("/api/app/payments").body());
        }
    }

    @Test
    void anActionThatDoesNotSayWhoStopsStartup() {
        refused("does not say who may call it", new Object() { @Read int a() { return 1; } });
        refused("is for EVERYONE", new Object() { @Write(EVERYONE) void a(Job job) {} });
        refused("is for EVERYONE", new Object() { @Read(EVERYONE) int a(User user) { return 1; } });
        refused("does not use", new Object() { @Read int a(User user) { return 1; } });
        refused("runs at a time", new Object() { @Write(at = "0 9 * * *") void a(Request request) {} });
    }

    private static void refused(String text, Object program) {
        var e = assertThrows(IllegalStateException.class, () -> Server.start(program).close());
        assertTrue(e.getMessage().contains(text), e.getMessage());
    }

    // ---- GUEST and @Write(limit = ...)

    static class GuestApp {
        @Read(GUEST)
        String who(User me) { return me.id() + ":" + me.name() + ":" + me.email(); }

        @Write(value = GUEST, limit = "2/hour, 5/hour for all")
        String tryJob(Job job, User me) { return "guest-" + me.id(); }

        @Write(value = ANY_USER, limit = "2/hour")
        int ping(int value) { return value; }

        @Write(value = ANY_USER, limit = "5/hour, 3/hour for all")
        int capped(int value) { return value; }

        @Read(ANY_USER)
        String membersOnly() { return "members"; }
    }

    @Test
    void aGuestGetsACookieKeepsTheSameUserAndCannotCallMemberActions() throws Exception {
        try (var blade = Server.start(new GuestApp())) {
            var r1 = TestSupport.rawExchange(blade.port(), "GET /api/guestApp/who HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n");
            assertEquals(200, r1.status);
            var setCookie = r1.header("set-cookie");
            assertTrue(setCookie != null && setCookie.startsWith("blade=") && setCookie.contains("HttpOnly"), "Expected guest cookie, got: " + setCookie);
            var cookie = setCookie.split(";", 2)[0];
            var guestBody = r1.body();
            assertTrue(guestBody.endsWith("::\""), "Guest must have empty name and email, got: " + guestBody);

            // Second request with cookie keeps the same user id.
            var r2 = TestSupport.rawExchange(blade.port(), "GET /api/guestApp/who HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(guestBody, r2.body());

            // Guest can start a GUEST job (with Sec-Fetch-Site: same-origin for cookie write).
            var jobReply = TestSupport.rawExchange(blade.port(), "POST /api/guestApp/tryJob HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                    + "\r\nCookie: " + cookie + "\r\nSec-Fetch-Site: same-origin\r\nContent-Type: application/json\r\nIdempotency-Key: g1\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}");
            assertEquals(200, jobReply.status, jobReply.body());
            assertTrue(jobReply.body().startsWith("\"guest-"), jobReply.body());

            // Guest cannot call member-only actions (401 Sign up first).
            var memberReply = TestSupport.rawExchange(blade.port(), "GET /api/guestApp/membersOnly HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port()
                    + "\r\nCookie: " + cookie + "\r\nConnection: close\r\n\r\n");
            assertEquals(401, memberReply.status);
            assertTrue(memberReply.body().contains("Sign up first"), memberReply.body());

            // Becoming a guest is limited to 10/hour per IP (1 already made above).
            for (int i = 0; i < 9; i++) {
                assertEquals(200, TestSupport.rawExchange(blade.port(), "GET /api/guestApp/who HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n").status);
            }
            assertEquals(429, TestSupport.rawExchange(blade.port(), "GET /api/guestApp/who HTTP/1.1\r\nHost: 127.0.0.1:" + blade.port() + "\r\nConnection: close\r\n\r\n").status);
        }

        // Startup rules for GUEST.
        refused("must take a User", new Object() { @Read(GUEST) String a() { return "x"; } });
        refused("Give it a lid on the whole", new Object() { @Write(GUEST) void a(Job job, User me) {} });
        refused("Give it a lid on the whole", new Object() { @Write(value = GUEST, limit = "3/day") void a(Job job, User me) {} });
    }

    @Test
    void aWriteLimitRefusesCallsBeyondTheWindowAndResetsWithTheClock() {
        try (var blade = Server.start(new GuestApp())) {
            var ann = Client.of(blade, "Ann");
            var bob = Client.of(blade, "Bob");

            // Bad input does not count toward the limit.
            assertEquals(400, ann.post("/api/guestApp/ping", "{\"value\":\"bad\"}").status());
            assertEquals(200, ann.post("/api/guestApp/ping", "{\"value\":1}").status());
            assertEquals(200, ann.post("/api/guestApp/ping", "{\"value\":2}").status());
            assertEquals(429, ann.post("/api/guestApp/ping", "{\"value\":3}").status(), "Per-user 2/hour reached");

            // Global lid (3/hour for all) stops before per-user 5/hour.
            assertEquals(200, ann.post("/api/guestApp/capped", "{\"value\":1}").status());
            assertEquals(200, ann.post("/api/guestApp/capped", "{\"value\":2}").status());
            assertEquals(200, bob.post("/api/guestApp/capped", "{\"value\":3}").status());
            assertEquals(429, bob.post("/api/guestApp/capped", "{\"value\":4}").status(), "Global 3/hour lid reached");

            // Advancing clock past the hour resets the window.
            blade.advance(Duration.ofHours(1).plusMinutes(1));
            assertEquals(200, ann.post("/api/guestApp/ping", "{\"value\":4}").status());
            assertEquals(200, ann.post("/api/guestApp/ping", "{\"value\":5}").status());
            assertEquals(429, bob.post("/api/guestApp/ping", "{\"value\":6}").status(), "Same IP 2/hour reached");
            assertEquals(200, bob.post("/api/guestApp/capped", "{\"value\":5}").status());
        }

        refused("is not a limit", new Object() { @Write(value = EVERYONE, limit = "3/week") void a() {} });
    }

    // ---- Stranger replay on USER reads

    static class LeakyApp {
        @Read
        String leaking(User me) {
            if (me.id() < 0) return "";
            return "same-for-all";
        }

        @Read
        java.util.List<String> emptyForMe(User me) {
            return me.id() > 0 ? java.util.List.of() : java.util.List.of("x");
        }
    }

    @Test
    void aUserReadThatReturnsTheSameToAStrangerFailsTheTest() {
        var blade = Server.start(new LeakyApp());
        var ann = blade.signIn("Ann");
        assertEquals(java.util.List.of(), blade.as(ann).call(LeakyApp::emptyForMe));
        var callEx = assertThrows(RuntimeException.class, () -> blade.as(ann).call(LeakyApp::leaking));
        assertTrue(callEx.getMessage().contains("leaking") && callEx.getMessage().contains("stranger") && callEx.getMessage().contains("same-for-all"),
                callEx.getMessage());
        var closeEx = assertThrows(RuntimeException.class, blade::close);
        assertTrue(closeEx.getMessage().contains("leaking"), closeEx.getMessage());
    }

    // ---- Blade.as(user).call, Request.of, Model

    @Test
    void testsCallActionsThroughBladeWithRequestOfAndAFalseModel() {
        var model = Model.of(Model.says("hi"), Model.calls("open"));
        try (var blade = Server.make("create table payment(text text not null)").startAndDrop(new App(), model)) {
            var admin = blade.signIn("Admin");
            var bob = blade.signIn("Bob");

            assertEquals(1, blade.as(bob).call(App::open));
            assertEquals(2, blade.as(bob).call(App::members));
            assertThrows(Problem.class, () -> blade.as(bob).call(App::admins));
            assertEquals(3, blade.as(admin).call(App::admins));

            // Job through Blade.as(user).call: returns null when waiting, then finishes after answer.
            assertNull(blade.as(bob).call(App::trip));
            blade.answer(true);
            blade.answer(true);

            // Webhook through Request.of with case-insensitive headers.
            var body = "paid: 99";
            var unsigned = Request.of(body);
            var sig = unsigned.hmac(new Secret("secret"), body);
            var signed = Request.of(body, "signature", sig);
            assertEquals(sig, signed.header("Signature"));
            blade.as(bob).call(App::paid, signed);
            assertEquals(1, blade.as(bob).call(App::payments));
        }

        // Odd number of header arguments to Request.of fails.
        assertThrows(IllegalArgumentException.class, () -> Request.of("body", "only-name"));
        // Two Models to Blade.run fails.
        var ex = assertThrows(IllegalStateException.class, () -> Server.start(new App(), Model.says("a"), Model.says("b")).close());
        assertTrue(ex.getMessage().contains("one Model"), ex.getMessage());
    }
}
