package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Test;

import java.io.FileNotFoundException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What happens around a call: its failures, and closing while it runs. */
class LifecycleTest {
    private static final String TABLE = "create table note(id integer not null)";

    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch leave = new CountDownLatch(1);
    private final AtomicReference<Blade> running = new AtomicReference<>();

    // Blade does not let a write wait or close it, but it cannot see behind a Runnable that was made elsewhere.
    private final Runnable close = () -> running.get().close();
    private final Runnable wait = () -> {
        entered.countDown();
        try {
            leave.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    };

    /** An inner class, so that the fields above are not fields of the program. */
    class App {
        @Read(EVERYONE)
        List<Integer> notes() { return Db.list(Integer.class, "select id from note order by id"); }

        @Write(EVERYONE)
        void add(int id) { Db.run("insert into note values(?)", id); }

        @Write(EVERYONE)
        void addSlowly(int id) {
            add(id);
            wait.run();
        }

        @Read(EVERYONE)
        void closeInRead() { close.run(); }

        @Write(EVERYONE)
        void closeInWrite() {
            add(99);
            close.run();
        }

        @Write(ADMIN)
        void closeInJob(Job job) { close.run(); }

        @Read(EVERYONE)
        String readMissingFile() throws FileNotFoundException {
            throw new FileNotFoundException("/secret/path");
        }
    }

    @Test
    void closingFromInsideAnActionFailsTheCallAndBladeKeepsRunning() throws Exception {
        try (var blade = Server.make(TABLE).startAndDrop(new App())) {
            running.set(blade);
            long start = System.nanoTime();
            assertEquals(500, TestSupport.get(blade.port(), "/api/app/closeInRead").status);
            assertEquals(500, TestSupport.postJson(blade.port(), "/api/app/closeInWrite", "{}").status);
            assertEquals(500, TestSupport.postJob(blade.port(), "app/closeInJob", "{}", "k").status);
            assertTrue(System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5), "close waited for its own action");
            assertEquals("[]", TestSupport.get(blade.port(), "/api/app/notes").body());
        }
    }

    @Test
    void closeWaitsForARunningWriteAndSavesIt() throws Exception {
        var database = Server.make(TABLE);
        var blade = database.run(new App());
        var write = post(blade, "addSlowly", "{\"id\":1}");
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        var closing = CompletableFuture.runAsync(blade::close);
        assertThrows(TimeoutException.class, () -> closing.get(1500, TimeUnit.MILLISECONDS), "close did not wait");
        leave.countDown();
        closing.get(5, TimeUnit.SECONDS);
        assertEquals(204, write.get(5, TimeUnit.SECONDS).status);
        try (var again = database.startAndDrop(new App())) {
            assertEquals("[1]", TestSupport.get(again.port(), "/api/app/notes").body());
        }
    }

    @Test
    void anIOExceptionOfTheProgramIsAnOrdinaryFailure() throws Exception {
        try (var blade = Server.make(TABLE).startAndDrop(new App())) {
            var reply = TestSupport.get(blade.port(), "/api/app/readMissingFile");
            TestSupport.assertErrorJson(reply, 500, "log");
            assertFalse(reply.body().contains("secret"), reply.body());
        }
    }

    @Test
    void aProblemNeedsAMessage() {
        assertThrows(NullPointerException.class, () -> new Problem(null));
    }

    private static CompletableFuture<TestSupport.RawResponse> post(Blade blade, String action, String json) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return TestSupport.postJson(blade.port(), "/api/app/" + action, json);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, task -> Thread.ofPlatform().daemon().start(task));
    }
}
