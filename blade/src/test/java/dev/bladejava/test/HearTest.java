package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Hearing messages from users and from transactions, starting jobs as a user, and moving one clock for everything. */
class HearTest {
    private final Server database = Server.make("""
            create table note(text text not null);
            create table tick(at timestamptz not null)""");

    @AfterEach
    void drop() {
        database.drop();
    }

    record Receipt(long amount, String currency) {}

    static class ChatApp {
        @Write
        String chat(Job job, User me) {
            var first = job.hear(Duration.ofHours(1)).orElse("none1");
            var second = job.hear(Duration.ofHours(1)).orElse("none2");
            return me.name() + ":" + first + "," + second;
        }

        @Write
        String askThenHear(Job job, User me) {
            if (!job.ask(me.id(), "Start?")) return "no";
            return job.hear(Duration.ofMinutes(30)).orElse("timeout");
        }

        @Write(ADMIN)
        String waitForPay(Job job, String orderKey) {
            return job.hear(Receipt.class, orderKey, Duration.ofDays(1))
                    .map(r -> r.amount() + " " + r.currency())
                    .orElse("expired");
        }

        @Write(EVERYONE)
        void webhookPay(String orderKey, long amount, boolean fail) {
            Job.say(orderKey, new Receipt(amount, "EUR"));
            if (fail) throw new Problem("Bad webhook");
        }
    }

    @Test
    void aJobHearsTheUsersMessagesInOrderAndSurvivesARestart() throws Exception {
        long chatId;
        long askId;
        String bobToken;
        String cidToken;
        try (var blade = database.run(new ChatApp())) {
            bobToken = blade.signIn("Bob");
            cidToken = blade.signIn("Cid");
            var bob = new Client(blade.port(), bobToken);
            var cid = new Client(blade.port(), cidToken);

            var started = bob.post("/api/chatApp/chat", "{}", "c1");
            assertEquals(202, started.status());
            assertTrue(started.body().contains("\"listening\""), started.body());
            chatId = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(started.body())).get("job"));

            // Another user cannot send a message to Bob's job.
            assertEquals(404, cid.post("/api/blade/jobs/" + chatId, "{\"say\":\"hijack\"}", "m0").status());

            // Send first message with Idempotency-Key; repeat is idempotent, different body with same key is 400.
            assertEquals(204, bob.post("/api/blade/jobs/" + chatId, "{\"say\":\"hello\"}", "m1").status());
            awaitState(bob, chatId, "listening"); // moved on to second hear
            assertEquals(204, bob.post("/api/blade/jobs/" + chatId, "{\"say\":\"hello\"}", "m1").status(), "repeat after consumption is a no-op");
            assertEquals(400, bob.post("/api/blade/jobs/" + chatId, "{\"say\":\"other\"}", "m1").status(), "same key with other text is refused");

            // A message sent while the job is NOT listening (asking) waits its turn.
            var asking = bob.post("/api/chatApp/askThenHear", "{}", "a1");
            assertEquals(202, asking.status());
            askId = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(asking.body())).get("job"));
            assertEquals(204, bob.post("/api/blade/jobs/" + askId, "{\"say\":\"queued\"}", "q1").status());
        }

        // Restart: still listening for the second message, and queued message survives too.
        try (var blade = database.run(new ChatApp())) {
            var bob = new Client(blade.port(), bobToken);
            awaitState(bob, chatId, "listening");
            assertEquals(204, bob.post("/api/blade/jobs/" + chatId, "{\"say\":\"world\"}", "m2").status());
            var done = awaitState(bob, chatId, "done");
            assertEquals("Bob:hello,world", done.get("result"));

            // Answer the asking job -> it immediately consumes the queued message!
            assertEquals(204, bob.post("/api/blade/jobs/" + askId, "{\"answer\":true}").status());
            var askDone = awaitState(bob, askId, "done");
            assertEquals("queued", askDone.get("result"));

            // Stopping a listening job works.
            var toStop = bob.post("/api/chatApp/chat", "{}", "c2");
            long stopId = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(toStop.body())).get("job"));
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            assertEquals(204, admin.post("/api/blade/jobs/" + stopId, "{\"stop\":true}").status());
            assertEquals("failed", awaitState(admin, stopId, "failed").get("state"));
        }
    }

    @Test
    void aJobHearsKeyedValuesFromTransactionsAndTimesOutWithTheClock() throws Exception {
        try (var blade = database.run(new ChatApp())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());

            // 1. Job listens first, failed webhook sends nothing, good webhook delivers Receipt.
            var waiting = admin.post("/api/chatApp/waitForPay", "{\"orderKey\":\"ord-1\"}", "w1");
            assertEquals(202, waiting.status());
            assertTrue(waiting.body().contains("\"listening\""), waiting.body());
            long id1 = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(waiting.body())).get("job"));

            assertEquals(400, admin.post("/api/chatApp/webhookPay", "{\"orderKey\":\"ord-1\",\"amount\":999,\"fail\":true}").status());
            assertEquals("listening", job(admin, id1).get("state"), "rolled-back Job.say sends nothing");

            assertEquals(204, admin.post("/api/chatApp/webhookPay", "{\"orderKey\":\"ord-1\",\"amount\":50,\"fail\":false}").status());
            assertEquals("50 EUR", awaitState(admin, id1, "done").get("result"));

            // 2. Job.say BEFORE anyone listens waits and is delivered when hear runs.
            assertEquals(204, admin.post("/api/chatApp/webhookPay", "{\"orderKey\":\"ord-2\",\"amount\":75,\"fail\":false}").status());
            var immediate = admin.post("/api/chatApp/waitForPay", "{\"orderKey\":\"ord-2\"}", "w2");
            assertEquals(200, immediate.status(), immediate.body());
            assertEquals("\"75 EUR\"", immediate.body());

            // 3. Message older than 30 days expires; hear times out when clock moves past its duration.
            assertEquals(204, admin.post("/api/chatApp/webhookPay", "{\"orderKey\":\"ord-old\",\"amount\":10,\"fail\":false}").status());
            blade.advance(Duration.ofDays(31));
            var oldWaiting = admin.post("/api/chatApp/waitForPay", "{\"orderKey\":\"ord-old\"}", "w3");
            assertEquals(202, oldWaiting.status());
            long id3 = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(oldWaiting.body())).get("job"));
            blade.advance(Duration.ofDays(1).plusMinutes(1));
            assertEquals("expired", awaitState(admin, id3, "done").get("result"));
        }
    }

    static class StartAsUserApp {
        @Write(EVERYONE)
        void webhook(Request request) {
            var email = request.body();
            long userId = Db.one(Long.class, "select user_id from logins where login = 'password' and login_id = ?", email);
            Job.start("welcome:" + email, userId, this::welcome, "via-webhook");
        }

        @Write
        void triggerByCaller(User me, String note) {
            Job.start("caller:" + me.id() + ":" + note, this::welcome, note);
        }

        @Write
        void welcome(Job job, User me, String note) {
            job.save(this::record, me.id() + ":" + me.name() + ":" + note);
        }

        void record(String text) {
            Db.run("insert into note values(?)", text);
        }

        @Read(EVERYONE)
        List<String> notes() {
            return Db.list(String.class, "select text from note order by text");
        }
    }

    @Test
    void jobStartCanRunAsTheCallerOrAsAUserFoundInLogins() {
        try (var blade = database.run(new StartAsUserApp())) {
            var ann = blade.signIn("Ann");
            var bob = blade.signIn("Bob");

            blade.as(ann).call(StartAsUserApp::webhook, Request.of("bob@example.com"));
            blade.as(ann).call(StartAsUserApp::triggerByCaller, "hi");
            blade.advance(Duration.ZERO);

            var notes = blade.as(ann).call(StartAsUserApp::notes);
            assertEquals(2, notes.size(), notes.toString());
            assertTrue(notes.stream().anyMatch(n -> n.endsWith(":Bob:via-webhook")), notes.toString());
            assertTrue(notes.stream().anyMatch(n -> n.endsWith(":Ann:hi")), notes.toString());
        }
    }

    static class OneClockApp {
        @Write(at = "0 * * * *")
        void hourly() {
            Db.run("insert into tick values(now())");
        }

        @Write(ADMIN)
        List<String> timeline(Job job) {
            var events = new ArrayList<String>();
            var t0 = job.now();
            events.add("start:" + t0);
            job.sleep(Duration.ofHours(2));
            var t1 = job.now();
            events.add("slept:" + Duration.between(t0, t1).toHours());
            boolean asked = job.ask("Continue?", Duration.ofHours(3));
            events.add("asked:" + asked);
            var heard = job.hear(Duration.ofHours(4));
            events.add("heard:" + heard.isPresent());
            var dbNow = job.save(this::readNow);
            events.add("elapsed:" + Duration.between(t0, dbNow).toHours());
            return events;
        }

        Instant readNow() {
            return Db.now();
        }

        @Read(EVERYONE)
        int ticks() {
            return Db.one(int.class, "select count(*)::int from tick");
        }
    }

    @Test
    void theTestClockMovesJobNowAtSleepAskHearAndSqlNowTogether() throws Exception {
        try (var blade = database.run(new OneClockApp())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            var started = admin.post("/api/oneClockApp/timeline", "{}", "t1");
            assertEquals(202, started.status());
            long id = TestSupport.Json.asLong(TestSupport.Json.asObject(TestSupport.Json.parse(started.body())).get("job"));
            assertEquals("sleeping", job(admin, id).get("state"));

            // Advance 2h + 1m -> sleep finishes, enters asking, and hourly @Write(at) ran.
            blade.advance(Duration.ofHours(2).plusMinutes(1));
            assertEquals("asking", job(admin, id).get("state"));
            assertTrue(Integer.parseInt(admin.get("/api/oneClockApp/ticks").body()) >= 1);

            // Advance 3h + 1m -> ask times out as false, enters listening.
            blade.advance(Duration.ofHours(3).plusMinutes(1));
            assertEquals("listening", job(admin, id).get("state"));

            // Advance 4h + 1m -> hear times out as empty, job finishes, Db.now() reflects all ~9 hours!
            blade.advance(Duration.ofHours(4).plusMinutes(1));
            var done = awaitState(admin, id, "done");
            @SuppressWarnings("unchecked")
            var result = (List<String>) done.get("result");
            assertEquals("slept:2", result.get(1));
            assertEquals("asked:false", result.get(2));
            assertEquals("heard:false", result.get(3));
            assertEquals("elapsed:9", result.get(4));
        }
    }

    private static Map<String, Object> job(Client client, long id) {
        return TestSupport.Json.asObject(TestSupport.Json.parse(client.get("/api/blade/jobs/" + id).body()));
    }

    private static Map<String, Object> awaitState(Client client, long id, String state) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        var current = job(client, id);
        while (!state.equals(current.get("state"))) {
            assertTrue(System.nanoTime() < deadline, "Expected " + state + ", got: " + current);
            Thread.sleep(10);
            current = job(client, id);
        }
        return current;
    }
}
