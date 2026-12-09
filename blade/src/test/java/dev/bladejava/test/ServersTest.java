package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import com.sun.net.httpserver.HttpServer;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Several servers and versions on one database, and what runs without a caller. KillTest has kill -9. */
class ServersTest {
    private final Server database = Server.make("create table note(text text not null)");
    private final List<String> world = new CopyOnWriteArrayList<>();

    @AfterEach
    void drop() {
        database.drop();
    }

    private static Client admin(Blade blade) {
        return new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
    }

    private static void until(BooleanSupplier condition) throws InterruptedException {
        for (long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20); !condition.getAsBoolean(); Thread.sleep(10)) {
            assertTrue(System.nanoTime() < end, "nothing happened in 20 seconds");
        }
    }

    // ---- Versions

    class Old {
        @Write(ADMIN)
        String who(Job job, int number) {
            job.sleep(Duration.ofMillis(1));
            return job.save(this::name);
        }

        String name() { return "old"; }
    }

    class New extends Old {
        @Override
        String name() { return "new"; }
    }

    @Test
    void theNewestVersionTakesTheJobsAndTheOldOneTakesThemBackWhenItIsGone() throws Exception {
        try (var old = database.run(new Old())) {
            assertEquals("\"old\"", result(old, 1));
            try (var next = database.run(new New())) {
                Thread.sleep(6000); // until the old one has seen it
                for (int number = 2; number < 6; number++) assertEquals("\"new\"", result(old, number));
            }
            Thread.sleep(6000);
            assertEquals("\"old\"", result(old, 6));
        }
    }

    private static String result(Blade blade, int number) throws Exception {
        until(() -> admin(blade).post("/api/old/who", "{\"number\":" + number + "}", "k" + number).status() == 200);
        return admin(blade).post("/api/old/who", "{\"number\":" + number + "}", "k" + number).body();
    }

    private final CountDownLatch leave = new CountDownLatch(1);

    class Slow {
        @Write(ADMIN)
        void work(Job job) {
            job.retry(this::first);
            job.save(this::second);
        }

        void first() throws InterruptedException {
            world.add("first");
            leave.await(8, TimeUnit.SECONDS);
        }

        void second() { world.add("second"); }
    }

    @Test
    void aServerThatStopsHandsItsJobsOverAtOnce() throws Exception {
        try (var other = database.run(new Slow())) {
            try (var stopping = database.run(new Slow())) {
                assertEquals(202, admin(stopping).post("/api/slow/work", "{}", "a").status());
                leave.countDown();
            }
            until(() -> world.contains("second"));
            assertEquals(List.of("first", "second"), world.stream().distinct().toList());
        }
    }

    // ---- Without a caller

    static class Clock {
        @Write(at = "0 3 * * *")
        void clean() { Db.run("insert into note values('clean')"); }

        @Write(at = "30 3 * * *")
        void report(Job job) { job.save(this::note, "report"); }

        @Write(at = "45 3 * * *")
        void broken() {
            Db.run("insert into note values('broken')");
            throw new IllegalStateException("a bug");
        }

        void note(String text) { Db.run("insert into note values(?)", text); }

        @Read(EVERYONE)
        List<String> notes() { return Db.list(String.class, "select text from note order by text"); }
    }

    @Test
    void whatRunsAtATimeRunsOnceOnAllServersAndMissedTimesOnce() {
        try (var one = database.run(new Clock()); var two = database.run(new Clock())) {
            assertEquals("[]", admin(one).get("/api/clock/notes").body());
            one.advance(Duration.ofDays(1));
            assertEquals("[\"clean\",\"report\"]", admin(two).get("/api/clock/notes").body());
            two.advance(Duration.ofDays(3));
            assertEquals("[\"clean\",\"clean\",\"report\",\"report\"]", admin(one).get("/api/clock/notes").body());
        }
    }

    class Shop {
        @Write(EVERYONE)
        void order(String person, boolean good) {
            Job.start("mail " + person, this::mail, person);
            if (!good) throw new Problem("Not this one");
        }

        @Write(ADMIN)
        void mail(Job job, String person) { job.once(this::send, person); }

        void send(String person) { world.add(person); }
    }

    @Test
    void aJobStartedInATransactionBelongsToItAndStartsOnce() throws Exception {
        try (var blade = database.run(new Shop())) {
            assertEquals(400, admin(blade).post("/api/shop/order", "{\"person\":\"Ann\",\"good\":false}").status());
            for (int i = 0; i < 2; i++) assertEquals(204, admin(blade).post("/api/shop/order", "{\"person\":\"Bob\",\"good\":true}").status());
            until(() -> !world.isEmpty());
            blade.advance(Duration.ZERO);
            assertEquals(List.of("Bob"), world);
        }
    }

    // ---- Waiting

    static class Waits {
        @Write(ADMIN)
        String trip(Job job) {
            if (!job.ask("Go?", Duration.ofDays(2))) return "no answer";
            job.sleep(Duration.ofDays(30));
            return "went";
        }

        @Write
        String visit(Job job, User me, int number) { return job.ask(me.id(), me.name() + "?") ? "yes" : "no"; }
    }

    @Test
    void aTestAnswersAndMovesTheClock() {
        try (var blade = database.run(new Waits())) {
            var ann = admin(blade);
            ann.post("/api/waits/trip", "{}", "late");
            blade.advance(Duration.ofDays(1));
            assertEquals(202, ann.post("/api/waits/trip", "{}", "late").status());
            blade.advance(Duration.ofDays(1).plusMinutes(1));
            assertEquals("\"no answer\"", ann.post("/api/waits/trip", "{}", "late").body());

            ann.post("/api/waits/trip", "{}", "answered");
            blade.answer(true);
            assertEquals("{\"job\":2,\"state\":\"sleeping\"}", ann.post("/api/waits/trip", "{}", "answered").body());
            blade.advance(Duration.ofDays(30));
            assertEquals("\"went\"", ann.post("/api/waits/trip", "{}", "answered").body());
        }
    }

    @Test
    void aUserHasAtMostAHundredOpenJobs() {
        try (var blade = database.run(new Waits())) {
            var bob = Client.of(blade, "Bob");
            for (int i = 0; i < 100; i++) assertEquals(202, bob.post("/api/waits/visit", "{\"number\":" + i + "}", "k" + i).status());
            assertEquals(400, bob.post("/api/waits/visit", "{\"number\":100}", "k100").status());
            assertEquals(202, admin(blade).post("/api/waits/visit", "{\"number\":0}", "k0").status());
        }
    }

    @Test
    void aJobThatNeedsAPersonSendsAnAlertUntilItIsTaken() throws Exception {
        BlockingQueue<String> alerts = new LinkedBlockingQueue<>();
        var isDown = new AtomicBoolean(true);
        var phone = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        phone.createContext("/", exchange -> {
            alerts.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(isDown.getAndSet(false) ? 500 : 204, -1);
            exchange.close();
        });
        phone.start();
        try (var blade = database.alerts(URI.create("http://127.0.0.1:" + phone.getAddress().getPort())).run(new Waits());
             var db = DriverManager.getConnection(database.jdbc())) {
            admin(blade).post("/api/waits/trip", "{}", "a");
            assertEquals("{\"job\":1,\"action\":\"waits.trip\",\"state\":\"asking\",\"text\":\"waits.trip, job 1: Go?\"}", alerts.poll(10, TimeUnit.SECONDS));
            blade.advance(Duration.ofMinutes(1));
            assertTrue(String.valueOf(alerts.poll(10, TimeUnit.SECONDS)).contains("Go?"));
            until(() -> {
                try (var rows = db.createStatement().executeQuery("select from blade_job where alert_at is not null")) {
                    return !rows.next();
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
        } finally {
            phone.stop(0);
        }
    }
}
