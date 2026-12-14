package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.User;
import dev.bladejava.Write;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every state of a job, every answer, and what a restart or other code makes of it. ProcessTest has kill -9. */
class JobsTest {
    private final Server database = Server.make("create table note(text text not null); create table seat(person text not null unique)");

    @AfterEach
    void drop() {
        database.drop();
    }

    /** What really happened outside. Not a field of a program, so it outlives a restart like the world does. */
    private final List<String> world = new CopyOnWriteArrayList<>();

    /** Programs in these tests do things to the world, and may fail at it. */
    class Outside {
        String pay(String person) {
            world.add("pay " + person);
            return "receipt for " + person;
        }

        void mail(String person) { world.add("mail " + person); }

        int fail() {
            world.add("fail");
            throw new IllegalStateException("The network is down");
        }
    }

    // ---- Calling

    @Test
    void aRepeatedKeyGetsTheFirstResultAndDoesNothingAgain() throws Exception {
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            String order(Job job, String person) { return job.once(this::pay, person); }

            @Write(EVERYONE)
            int note(String text) {
                Db.run("insert into note values(?)", text);
                return Db.one(int.class, "select count(*) from note");
            }
        })) {
            refused(400, "Idempotency-Key", TestSupport.postJson(blade.port(), "/api/jobsTest/order", "{\"person\":\"Ann\"}"));
            for (int i = 0; i < 2; i++) {
                assertEquals("\"receipt for Ann\"", call(blade, "order", "{\"person\":\"Ann\"}", "a").body());
                assertEquals("1", call(blade, "note", "{\"text\":\"x\"}", "a").body());
            }
            assertEquals(List.of("pay Ann"), world);
            refused(400, "was used with other arguments", call(blade, "order", "{\"person\":\"Bob\"}", "a"));
            refused(400, "was used with other arguments", call(blade, "note", "{\"text\":\"y\"}", "a"));
            assertEquals("2", call(blade, "note", "{\"text\":\"x\"}", "b").body());
        }
    }

    @Test
    void twentyCallersWithOneKeyStartOneJob() throws Exception {
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            String order(Job job) { return job.once(this::pay, "Ann"); }
        }); var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            var answers = new ArrayList<Future<String>>();
            for (int i = 0; i < 20; i++) answers.add(callers.submit(() -> call(blade, "order", "{}", "a").body()));
            for (var answer : answers) assertEquals("\"receipt for Ann\"", answer.get(10, TimeUnit.SECONDS));
            assertEquals(List.of("pay Ann"), world);
        }
    }

    @Test
    void aCallThatFailsBeforeItDidAnythingLeavesNoRecord() throws Exception {
        var broken = new AtomicInteger(3);
        Supplier<Integer> next = broken::getAndDecrement;
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            String order(Job job) {
                switch (next.get()) {
                    case 3 -> throw new Problem("Closed on Sundays");
                    case 2 -> throw new IllegalStateException("a bug");
                    case 1 -> job.save(this::fail);
                    default -> { }
                }
                return job.once(this::pay, "Ann");
            }
        })) {
            refused(400, "Closed on Sundays", call(blade, "order", "{}", "a"));
            refused(500, "Something went wrong", call(blade, "order", "{}", "a"));
            refused(500, "Something went wrong", call(blade, "order", "{}", "a"));
            assertEquals("{\"jobs\":[]}", TestSupport.get(blade.port(), "/api/blade/jobs").body());
            assertEquals(200, call(blade, "order", "{}", "a").status);
        }
    }

    // ---- Questions

    @Test
    void aQuestionWaitsThroughARestartAndTakesOneAnswer() throws Exception {
        var program = new Outside() {
            @Write(ADMIN)
            String order(Job job, String person) {
                if (!job.ask("Pay " + person + "?")) throw Problem.forbidden("The owner said no").code("owner_said_no");
                return job.once(this::pay, person);
            }
        };
        long yes;
        long no;
        try (var blade = database.run(program)) {
            var waiting = call(blade, "order", "{\"person\":\"Ann\"}", "a");
            assertEquals(202, waiting.status);
            assertEquals("asking", waiting.jsonObject().get("state"));
            yes = id(waiting);
            assertEquals("Pay Ann?", job(blade, yes).get("question"));
            no = id(call(blade, "order", "{\"person\":\"Bob\"}", "b"));
        }
        try (var blade = database.run(program)) {
            await(blade, yes, "asking");
            await(blade, no, "asking");
            refused(409, "not waiting for this answer", settle(blade, yes, "{\"retry\":true}"));
            refused(409, "not waiting for this answer", settle(blade, yes, "{\"happened\":false}"));
            refused(400, "Send one of", settle(blade, yes, "{\"answer\":\"yes\"}"));
            refused(400, "Send one of", settle(blade, yes, "{}"));
            refused(404, "There is no job 99", settle(blade, 99, "{\"answer\":true}"));
            refused(404, "There is no job 99", TestSupport.get(blade.port(), "/api/blade/jobs/99"));

            assertEquals(204, settle(blade, yes, "{\"answer\":true}").status);
            assertEquals("receipt for Ann", await(blade, yes, "done").get("result"));
            refused(409, "is over", settle(blade, yes, "{\"answer\":false}"));
            refused(409, "is over", settle(blade, yes, "{\"stop\":true}"));

            settle(blade, no, "{\"answer\":false}");
            var failed = await(blade, no, "failed");
            assertEquals(List.of("The owner said no", "owner_said_no"), List.of(failed.get("error"), failed.get("code")));
            var again = call(blade, "order", "{\"person\":\"Bob\"}", "b");
            refused(403, "The owner said no", again);
            assertEquals("owner_said_no", again.jsonObject().get("code"));
            assertEquals(List.of("pay Ann"), world);
        }
    }

    // ---- once

    @Test
    void aFailedOnceAsksWhetherItHappened() throws Exception {
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            int order(Job job) { return job.once(this::fail) + 1; }

            @Write(ADMIN)
            void greet(Job job) { job.once(this::refuse); }

            void refuse() { throw new Problem("Even this does not say that nothing was sent"); }
        })) {
            var stuck = call(blade, "order", "{}", "a");
            assertEquals(202, stuck.status);
            long id = id(stuck);
            assertEquals("Did this happen? once fail", job(blade, id).get("reason"));
            assertEquals(List.of("happened", "not happened", "stop"), job(blade, id).get("answers"));
            refused(409, "not waiting", settle(blade, id, "{\"answer\":true}"));
            refused(409, "not waiting", settle(blade, id, "{\"retry\":true}"));
            refused(400, "Send what it returned too", settle(blade, id, "{\"happened\":true}"));
            refused(400, "result", settle(blade, id, "{\"happened\":true,\"result\":\"seven\"}"));
            refused(400, "result", settle(blade, id, "{\"happened\":true,\"result\":null}"));
            assertEquals(List.of("fail"), world, "nothing may be done while a person has not answered");

            settle(blade, id, "{\"happened\":false}");
            await(blade, id, "stuck");
            assertEquals(List.of("fail", "fail"), world);
            settle(blade, id, "{\"happened\":true,\"result\":7}");
            assertEquals("8", String.valueOf(await(blade, id, "done").get("result")));

            id = id(call(blade, "greet", "{}", "b"));
            settle(blade, id, "{\"happened\":true}");
            await(blade, id, "done");
        }
    }

    // ---- retry

    @Test
    void aRetryIsTriedFiveTimesAndThenWaitsForAPerson() throws Exception {
        var failures = new AtomicInteger(5 + 2);
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            String order(Job job) { return job.retry(this::lookUp); }

            String lookUp() { return failures.getAndDecrement() > 0 ? "no " + fail() : "found"; }
        })) {
            long id = id(call(blade, "order", "{}", "a"));
            assertEquals(List.of("retry", "stop"), await(blade, id, "stuck").get("answers"));
            assertEquals(5, world.size());
            settle(blade, id, "{\"retry\":true}");
            assertEquals("found", await(blade, id, "done").get("result"));
            assertEquals(7, world.size());
        }
    }

    @Test
    void aProblemOfAStepIsRecordedAndTheBodyCanGoAnotherWay() throws Exception {
        var program = new Outside() {
            @Write(ADMIN)
            String book(Job job, String person) {
                try {
                    job.save(this::take, person);
                } catch (Problem e) {
                    return job.ask(e.getMessage() + ". Wait?") ? "waiting" : "left";
                }
                return job.retry(this::price);
            }

            void take(String person) {
                Db.run("insert into seat values(?)", person);
                if (Db.one(int.class, "select count(*) from seat") > 1) throw new Problem("Full");
            }

            String price() { throw new Problem("No price today"); }

            @Read(EVERYONE)
            List<String> seats() { return Db.list(String.class, "select person from seat"); }
        };
        long id;
        try (var blade = database.run(program)) {
            refused(400, "No price today", call(blade, "book", "{\"person\":\"Ann\"}", "a"));
            id = id(call(blade, "book", "{\"person\":\"Bob\"}", "b"));
            assertEquals("[\"Ann\"]", TestSupport.get(blade.port(), "/api/jobsTest/seats").body(), "a failed save is undone, an ended one stays");
        }
        try (var blade = database.run(program)) {
            assertEquals("Full. Wait?", await(blade, id, "asking").get("question"));
            settle(blade, id, "{\"answer\":true}");
            assertEquals("waiting", await(blade, id, "done").get("result"));
        }
    }

    // ---- Bugs and changed code

    @Test
    void aBugDoesNotLoseAJob() throws Exception {
        class Broken extends Outside {
            @Write(ADMIN)
            String order(Job job) {
                var receipt = job.once(this::pay, "Ann");
                return receipt.substring(0, end());
            }

            int end() { throw new IllegalStateException("a bug"); }
        }
        long id;
        try (var blade = database.run(new Broken())) {
            id = id(call(blade, "broken/order", "{}", "a"));
            assertEquals(List.of("retry", "stop"), await(blade, id, "stuck").get("answers"));
            settle(blade, id, "{\"retry\":true}");
            await(blade, id, "stuck");
        }
        try (var blade = database.run(new Broken() {
            @Override
            int end() { return 7; }
        })) {
            assertEquals("receipt", await(blade, id, "done").get("result"));
            assertEquals(List.of("pay Ann"), world);
        }
    }

    @Test
    void aJobWhoseStuckStateCannotBeWrittenAtFirstIsStuckAndToldAndGoesOnLater() throws Exception {
        class Broken extends Outside {
            @Write(ADMIN)
            String order(Job job) {
                var receipt = job.once(this::pay, "Ann");
                return receipt.substring(0, end());
            }

            int end() { throw new IllegalStateException("a bug"); }
        }
        long id;
        try (var blade = database.run(new Broken())) {
            // The first time a job is to be stuck the database cancels it, as a statement_timeout would.
            database.sql("""
                    create sequence boom;
                    create function boom() returns trigger language plpgsql as $$ begin
                        if new.state = 'STUCK' and nextval('boom') = 1 then raise exception 'canceling statement' using errcode = '57014'; end if;
                        return new;
                    end $$;
                    create trigger boom before update on blade_job for each row execute function boom()""");
            id = id(call(blade, "broken/order", "{}", "a"));
            var stuck = await(blade, id, "stuck");
            assertEquals(List.of("retry", "stop"), stuck.get("answers"));
            assertTrue(stuck.get("reason").toString().contains("Recording a step failed"), stuck.toString());
            assertEquals(List.of("told"), rows("select case when alert_at is null then 'silent' else 'told' end from blade_job where owner is null and id = " + id));
            database.sql("drop trigger boom on blade_job; drop function boom(); drop sequence boom");
        }
        try (var blade = database.run(new Broken() {
            @Override
            int end() { return 7; }
        })) {
            assertEquals("receipt", await(blade, id, "done").get("result"));
            assertEquals(List.of("pay Ann"), world);
        }
    }

    @Test
    void aJobThatIsThisServersButRunsNowhereIsFoundAndStuck() throws Exception {
        class Asks {
            @Write(ADMIN)
            String order(Job job) { return job.ask("Go?") ? "went" : "stayed"; }
        }
        try (var blade = database.run(new Asks())) {
            long id = id(call(blade, "asks/order", "{}", "a"));
            await(blade, id, "asking");
            database.sql("update blade_job set state = 'WORKING', owner = (select id from blade_server) where id = " + id);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            var job = job(blade, id);
            while (!job.get("state").equals("stuck")) {
                assertTrue(System.nanoTime() < deadline, "not found: " + job);
                Thread.sleep(50);
                job = job(blade, id);
            }
            assertTrue(job.get("reason").toString().contains("stopped running it"), job.toString());
            assertEquals(List.of("told"), rows("select case when alert_at is null then 'silent' else 'told' end from blade_job where owner is null and id = " + id));
            settle(blade, id, "{\"retry\":true}");
            await(blade, id, "asking");
            blade.answer(true);
            assertEquals("went", await(blade, id, "done").get("result"));
        }
    }

    private List<String> rows(String sql) throws Exception {
        try (var db = DriverManager.getConnection(database.jdbc()); var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            var all = new ArrayList<String>();
            while (rows.next()) all.add(rows.getString(1));
            return all;
        }
    }

    class Payments {
        int pay(String person) {
            world.add("pay " + person);
            return 1;
        }
    }

    private Object orders() {
        return new Outside() {
            @Write(ADMIN)
            String order(Job job, String person) {
                var receipt = job.once(this::pay, person);
                job.ask("Mail " + person + "?");
                job.once(this::mail, person);
                return receipt;
            }
        };
    }

    @Test
    @Timeout(60)
    void codeThatDoesNotFitTheRecordDoesNothing() throws Exception {
        long id;
        try (var blade = database.run(orders())) {
            id = id(call(blade, "order", "{\"person\":\"Ann\"}", "a"));
        }
        var changed = Map.of(
                "did once pay (\"Ann\"), would now do once sendMoney (\"Ann\")", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, String person) { return job.once(this::sendMoney, person); }

                    String sendMoney(String person) { return pay(person); }
                },
                "would now do retry pay (\"Ann\")", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, String person) { return job.retry(this::pay, person); }
                },
                "would now do once pay (\"Ann!\")", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, String person) { return job.once(this::pay, person + "!"); }
                },
                "would now end before ask \"Mail Ann?\"", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, String person) { return job.once(this::pay, person); }
                },
                "would now fail before once pay", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, String person) { throw new Problem("Closed"); }
                },
                "gets another type from pay", new Payments() {
                    @Write(ADMIN)
                    int order(Job job, String person) { return job.once(this::pay, person); }
                },
                "takes other arguments", new Outside() {
                    @Write(ADMIN)
                    String order(Job job, int person) { return job.once(this::pay, "Ann"); }
                },
                "has no @Write with Job named jobsTest.order any more", new Outside() {
                    @Write(EVERYONE)
                    String order(String person) { return pay(person); }
                });
        try (var db = DriverManager.getConnection(database.jdbc()); var statement = db.createStatement()) {
            statement.executeUpdate("update blade_job set state = 'WORKING', wake_at = now()"); // or it would wait for its answer
        }
        for (var program : changed.entrySet()) {
            try (var blade = database.run(program.getValue())) {
                while (!String.valueOf(job(blade, id).get("reason")).contains(program.getKey())) Thread.sleep(5); // the last program left it stuck too
                var stuck = await(blade, id, "stuck");
                assertEquals(List.of("stop"), stuck.get("answers"));
                refused(409, "not waiting", settle(blade, id, "{\"retry\":true}"));
            }
        }
        assertEquals(List.of("pay Ann"), world);
        try (var blade = database.run(orders())) {
            await(blade, id, "asking");
            settle(blade, id, "{\"answer\":true}");
            await(blade, id, "done");
            assertEquals(List.of("pay Ann", "mail Ann"), world);
        }
    }

    @Test
    void catchingEverythingDoesNotGetPastAStuckStep() throws Exception {
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            String order(Job job) {
                for (int i = 0; i < 3; i++) {
                    try {
                        job.once(this::fail);
                    } catch (Throwable e) {
                        // What an agent writes to make an error go away.
                    }
                    try {
                        job.once(this::mail, "Ann");
                    } catch (Throwable e) {
                        // The same.
                    }
                }
                return "all good";
            }
        })) {
            assertEquals("Did this happen? once fail", job(blade, id(call(blade, "order", "{}", "a"))).get("reason"));
            assertEquals(List.of("fail"), world);
        }
    }

    @Test
    void moreThanTenThousandStepsAreStuck() throws Exception {
        var program = new Outside() {
            @Write(ADMIN)
            void count(Job job) {
                job.ask("Go on?");
                for (int i = 0; i < 10_000; i++) job.now();
                job.once(this::mail, "Ann");
            }
        };
        long id;
        try (var blade = database.run(program)) {
            id = id(call(blade, "count", "{}", "a"));
        }
        // The question is answered, and almost all steps are there.
        try (var db = DriverManager.getConnection(database.jdbc()); var statement = db.createStatement()) {
            statement.executeUpdate("update blade_step set state = 'DONE', result = 'true'");
            statement.executeUpdate("update blade_job set state = 'WORKING', wake_at = now()");
            statement.executeUpdate("insert into blade_step select " + id + ", i, 'NOW', 'now', '[]', 'DONE', '\"2026-01-01T00:00:00Z\"', 0 from generate_series(1, 9998) i");
        }
        try (var blade = database.run(program)) {
            var stuck = await(blade, id, "stuck");
            assertTrue(stuck.get("reason").toString().contains("takes more than 10000 steps"), stuck.get("reason").toString());
            assertEquals(List.of(), world);
        }
    }

    // ---- Time

    @Test
    void timeAndKeysAreTheSameAfterARestartAndASleepEndsWhenItWouldHave() throws Exception {
        var seen = new CopyOnWriteArrayList<List<Object>>();
        Consumer<List<Object>> see = seen::add;
        var program = new Outside() {
            @Write(ADMIN)
            void order(Job job) {
                see.accept(List.of(job.now(), job.key(), job.key()));
                job.sleep(Duration.ofSeconds(2));
                job.once(this::mail, "Ann");
            }
        };
        var start = Instant.now();
        long id;
        try (var blade = database.run(program)) {
            var sleeping = call(blade, "order", "{}", "a");
            assertEquals("sleeping", sleeping.jsonObject().get("state"));
            id = id(sleeping);
            Thread.sleep(1000);
        }
        try (var blade = database.run(program)) {
            await(blade, id, "done");
            var took = Duration.between(start, Instant.now());
            assertTrue(took.toMillis() >= 2000 && took.toMillis() < 2900, "slept " + took);
        }
        assertEquals(2, seen.size());
        assertEquals(seen.get(0), seen.get(1));
        assertNotEquals(seen.get(0).get(1), seen.get(0).get(2), "each key is new");
    }

    // ---- Stopping

    @Test
    void aPersonCanStopAJobInEveryState() throws Exception {
        var paying = new CountDownLatch(1);
        var leave = new CountDownLatch(1);
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            void order(Job job, String until) {
                switch (until) {
                    case "asking" -> job.ask("Go on?");
                    case "sleeping" -> job.sleep(Duration.ofDays(3));
                    case "stuck" -> job.once(this::fail);
                    default -> job.once(this::paySlowly);
                }
                job.once(this::mail, until);
            }

            void paySlowly() throws InterruptedException {
                paying.countDown();
                leave.await();
            }
        }); var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var state : List.of("asking", "sleeping", "stuck")) {
                long id = id(call(blade, "order", "{\"until\":\"" + state + "\"}", state));
                assertEquals(state, job(blade, id).get("state"));
                assertEquals(204, settle(blade, id, "{\"stop\":true}").status);
                assertEquals("Stopped by a person", job(blade, id).get("error"));
            }
            var working = callers.submit(() -> call(blade, "order", "{\"until\":\"working\"}", "w"));
            assertTrue(paying.await(5, TimeUnit.SECONDS));
            assertEquals(204, settle(blade, 4, "{\"stop\":true}").status);
            assertEquals(202, working.get(5, TimeUnit.SECONDS).status);
            leave.countDown();
            Thread.sleep(200);
            assertEquals(List.of("fail"), world, "nothing new is started");
            refused(409, "Stopped by a person", call(blade, "order", "{\"until\":\"working\"}", "w"));
        }
    }

    @Test
    void closingLetsARunningOnceEndAndStartsNothingNew() throws Exception {
        var paying = new CountDownLatch(1);
        var program = new Outside() {
            @Write(ADMIN)
            void order(Job job) {
                job.once(this::paySlowly);
                job.once(this::mail, "Ann");
            }

            void paySlowly() throws InterruptedException {
                paying.countDown();
                Thread.sleep(500);
                pay("Ann");
            }
        };
        try (var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            try (var blade = database.run(program)) {
                callers.submit(() -> call(blade, "order", "{}", "a"));
                assertTrue(paying.await(5, TimeUnit.SECONDS));
            }
        }
        assertEquals(List.of("pay Ann"), world);
        try (var blade = database.run(program)) {
            await(blade, 1, "done");
            assertEquals(List.of("pay Ann", "mail Ann"), world);
        }
    }

    // ---- What a job may do

    @Test
    void sixtyFourCallsOutsideRunAtATime() throws Exception {
        var running = new AtomicInteger();
        var most = new AtomicInteger();
        var full = new CountDownLatch(64);
        try (var blade = database.run(new Outside() {
            @Write(ADMIN)
            void look(Job job) { job.retry(this::lookSlowly); }

            void lookSlowly() throws InterruptedException {
                most.accumulateAndGet(running.incrementAndGet(), Math::max);
                full.countDown();
                full.await(5, TimeUnit.SECONDS);
                Thread.sleep(200); // for a 65th to come in
                running.decrementAndGet();
            }
        }); var callers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 100; i++) {
                var key = "k" + i;
                callers.submit(() -> call(blade, "look", "{}", key));
            }
            while (TestSupport.get(blade.port(), "/api/blade/jobs").body().split("\"state\":\"done\"").length < 101) Thread.sleep(50);
            assertEquals(64, most.get());
        }
    }

    /** What RulesTest cannot find in the code, because it is hidden behind a type of the JDK. */
    @Test
    void misuseThatTheRulesCannotSeeFailsWithTheFix() throws Exception {
        var messages = new CopyOnWriteArrayList<String>();
        Consumer<Runnable> attempt = work -> {
            try {
                work.run();
            } catch (IllegalStateException e) {
                messages.add(e.getMessage());
            }
        };
        Consumer<Runnable> attemptOnAnotherThread = work -> CompletableFuture.runAsync(() -> attempt.accept(work)).join();
        class Notes extends Outside {
            final Runnable counter = this::count;

            @Write(ADMIN)
            void order(Job job) {
                attempt.accept(counter);
                attemptOnAnotherThread.accept(job::now);
                job.retry(this::count);
                job.retry(this::note);
            }

            int count() { return Db.one(int.class, "select count(*) from note"); }

            void note() { attempt.accept(() -> Db.run("insert into note values('x')")); }
        }
        try (var blade = database.run(new Notes())) {
            assertEquals(204, call(blade, "notes/order", "{}", "a").status);
            assertEquals(3, messages.size(), messages.toString());
            assertTrue(messages.get(0).contains("through job.save"), messages.get(0));
            assertTrue(messages.get(1).contains("on the thread that runs it"), messages.get(1));
            assertTrue(messages.get(2).contains("read-only"), messages.get(2));
        }
    }

    // ---- Seeing

    @Test
    void jobsShowWhatWasDoneAndOpenOnesComeFirst() throws Exception {
        try (var blade = database.run(orders())) {
            long open = id(call(blade, "order", "{\"person\":\"Ann\"}", "a"));
            long done = id(call(blade, "order", "{\"person\":\"Bob\"}", "b"));
            settle(blade, done, "{\"answer\":true}");
            await(blade, done, "done");
            var states = TestSupport.Json.asArray(TestSupport.get(blade.port(), "/api/blade/jobs").jsonObject().get("jobs")).stream()
                    .map(job -> TestSupport.Json.asObject(job).get("state")).toList();
            assertEquals(List.of("asking", "done"), states);

            var job = job(blade, open);
            assertEquals("jobsTest.order", job.get("action"));
            assertEquals("Admin", job.get("caller"));
            assertEquals(Map.of("person", "Ann"), job.get("input"));
            assertEquals(Map.of("index", java.math.BigDecimal.ZERO, "kind", "once", "name", "pay", "input", List.of("Ann"), "state", "done", "result", "receipt for Ann"),
                    TestSupport.Json.asArray(job.get("steps")).getFirst());
            refused(405, "GET", TestSupport.postJson(blade.port(), "/api/blade/jobs", "{}"));
        }
    }

    // ---- What users do with their own, and what is left of it

    private final CountDownLatch paying = new CountDownLatch(1);
    private final CountDownLatch leave = new CountDownLatch(1);

    class Trips extends Outside {
        @Write(ANY_USER)
        String trip(Job job, User me, String by) {
            if (by.equals("bus")) return job.ask("Go?") ? me.name() + " goes" : "stays";
            job.once(this::paySlowly);
            return job.ask("Go?") ? "goes" : "stays";
        }

        void paySlowly() throws InterruptedException {
            paying.countDown();
            leave.await();
        }
    }

    @Test
    void usersStopTheirOwnJobsBetweenTwoSteps() throws Exception {
        try (var blade = database.run(new Trips())) {
            var bob = Client.of(blade, "Bob");
            assertEquals("{\"job\":1,\"state\":\"asking\"}", bob.post("/api/trips/trip", "{\"by\":\"bus\"}", "a").body());
            assertEquals(404, Client.of(blade, "Cid").post("/api/blade/jobs/1", "{\"stop\":true}").status());
            assertEquals(204, bob.post("/api/blade/jobs/1", "{\"stop\":true}").status());
            assertEquals("failed", job(blade, 1).get("state"));
            assertEquals(409, bob.post("/api/blade/jobs/1", "{\"stop\":true}").status());

            // In the middle of a payment nobody would know whether it happened.
            assertEquals(202, bob.post("/api/trips/trip", "{\"by\":\"plane\"}", "b").status());
            assertTrue(paying.await(5, TimeUnit.SECONDS));
            var early = bob.post("/api/blade/jobs/2", "{\"stop\":true}");
            assertEquals(409, early.status());
            assertTrue(early.body().contains("in the middle of a step"), early.body());
            leave.countDown();
            await(blade, 2, "asking");
            assertEquals(204, bob.post("/api/blade/jobs/2", "{\"stop\":true}").status());
        }
    }

    @Test
    void whatAFinishedJobGotAndAnsweredIsForgottenAfterNinetyDaysAndItsKeyIsNot() throws Exception {
        try (var blade = database.env(Map.of("BLADE_JOB_DAYS", "30", "BLADE_JOB_RETENTION_DAYS", "0")).run(new Trips())) {
            var bob = Client.of(blade, "Bob");
            bob.post("/api/trips/trip", "{\"by\":\"bus\"}", "done");
            blade.answer(true);
            assertEquals("\"Bob goes\"", bob.post("/api/trips/trip", "{\"by\":\"bus\"}", "done").body());
            bob.post("/api/trips/trip", "{\"by\":\"bus\"}", "open");
            blade.advance(Duration.ofDays(29));
            Thread.sleep(300);
            assertEquals(Map.of("by", "bus"), job(blade, 1).get("input"));

            blade.advance(Duration.ofDays(2));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (job(blade, 1).get("input") != null) {
                assertTrue(System.nanoTime() < deadline, job(blade, 1).toString());
                Thread.sleep(50);
            }
            try (var db = DriverManager.getConnection(database.jdbc()); var statement = db.createStatement();
                    var rows = statement.executeQuery("select j.*::text || coalesce((select string_agg(s.*::text, '') from blade_step s where job = j.id), '') "
                            + "from blade_job j where id = 1")) {
                rows.next();
                assertTrue(!rows.getString(1).contains("bus") && !rows.getString(1).contains("Bob") && !rows.getString(1).contains("Go?"), rows.getString(1));
            }
            assertEquals("done", job(blade, 1).get("state"));
            for (var by : List.of("bus", "plane")) {
                var again = bob.post("/api/trips/trip", "{\"by\":\"" + by + "\"}", "done");
                assertEquals(400, again.status(), "not done a second time");
                assertTrue(again.body().contains("is over, and what it answered was deleted"), again.body());
            }
            assertEquals(200, bob.get("/api/blade/jobs/1/events").status());
            assertEquals(Map.of("by", "bus"), job(blade, 2).get("input"), "an open one keeps everything");
        }
    }

    // ---- Help

    private static TestSupport.RawResponse call(Blade blade, String action, String json, String key) throws Exception {
        return TestSupport.postJob(blade.port(), action.contains("/") ? action : "jobsTest/" + action, json, key);
    }

    private static TestSupport.RawResponse settle(Blade blade, long id, String json) throws Exception {
        return TestSupport.postJson(blade.port(), "/api/blade/jobs/" + id, json);
    }

    private static long id(TestSupport.RawResponse reply) {
        assertEquals(202, reply.status, reply.body());
        return TestSupport.Json.asLong(reply.jsonObject().get("job"));
    }

    private static Map<String, Object> job(Blade blade, long id) throws Exception {
        return TestSupport.get(blade.port(), "/api/blade/jobs/" + id).jsonObject();
    }

    private static Map<String, Object> await(Blade blade, long id, String state) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        var job = job(blade, id);
        while (!job.get("state").equals(state)) {
            assertTrue(System.nanoTime() < deadline, "not " + state + ": " + job);
            Thread.sleep(5);
            job = job(blade, id);
        }
        return job;
    }

    private static void refused(int status, String text, TestSupport.RawResponse reply) {
        TestSupport.assertErrorJson(reply, status, text);
    }
}
