package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.User;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies BLADE_MAX_JOBS_PER_USER and BLADE_MAX_JOBS_CONCURRENT env configuration and validation. */
class JobLimitsConfigTest {
    private CountDownLatch entered;
    private CountDownLatch release;
    private final AtomicInteger inFlight = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();

    class BlockingJobs {
        @Write
        int work(Job job, User me, int n) {
            return job.retry(this::step, me.id() > 0 ? n : 0);
        }

        @Write(ADMIN)
        int adminWork(Job job, int n) {
            return job.retry(this::step, n);
        }

        int step(int n) throws InterruptedException {
            int now = inFlight.incrementAndGet();
            peak.accumulateAndGet(now, Math::max);
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
                return n;
            } finally {
                inFlight.decrementAndGet();
            }
        }
    }

    private void reset(int expectedConcurrent) {
        entered = new CountDownLatch(expectedConcurrent);
        release = new CountDownLatch(1);
        inFlight.set(0);
        peak.set(0);
    }

    @Test
    void maxJobsPerUserCanBeLoweredBelowDefaultFour() throws Exception {
        reset(2);
        try (var blade = Server.make().env(Map.of("BLADE_MAX_JOBS_PER_USER", "2")).startAndDrop(new BlockingJobs())) {
            var bob = Client.of(blade, "Bob");
            var calls = new ArrayList<CompletableFuture<Client.Reply>>();
            for (int i = 1; i <= 3; i++) {
                int n = i;
                calls.add(CompletableFuture.supplyAsync(() -> bob.post("/api/blockingJobs/work", "{\"n\":" + n + "}", "k" + n)));
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Thread.sleep(300);
            assertEquals(2, peak.get(), "BLADE_MAX_JOBS_PER_USER=2 must cap concurrent user jobs at 2");
            release.countDown();
            for (var c : calls) assertTrue(c.get(10, TimeUnit.SECONDS).status() < 300);
        }
    }

    @Test
    void maxJobsPerUserCanBeRaisedAboveDefaultFour() throws Exception {
        reset(6);
        try (var blade = Server.make().env(Map.of("BLADE_MAX_JOBS_PER_USER", "6")).startAndDrop(new BlockingJobs())) {
            var bob = Client.of(blade, "Bob");
            var calls = new ArrayList<CompletableFuture<Client.Reply>>();
            for (int i = 1; i <= 6; i++) {
                int n = i;
                calls.add(CompletableFuture.supplyAsync(() -> bob.post("/api/blockingJobs/work", "{\"n\":" + n + "}", "hi" + n)));
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS), "All 6 jobs should run concurrently when BLADE_MAX_JOBS_PER_USER=6");
            assertEquals(6, peak.get());
            release.countDown();
            for (var c : calls) assertTrue(c.get(10, TimeUnit.SECONDS).status() < 300);
        }
    }

    @Test
    void maxJobsConcurrentLimitsOutsideRetryCalls() throws Exception {
        reset(2);
        try (var blade = Server.make().env(Map.of("BLADE_MAX_JOBS_CONCURRENT", "2")).startAndDrop(new BlockingJobs())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            var calls = new ArrayList<CompletableFuture<Client.Reply>>();
            for (int i = 1; i <= 3; i++) {
                int n = i;
                calls.add(CompletableFuture.supplyAsync(() -> admin.post("/api/blockingJobs/adminWork", "{\"n\":" + n + "}", "c" + n)));
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Thread.sleep(300);
            assertEquals(2, peak.get(), "BLADE_MAX_JOBS_CONCURRENT=2 must cap concurrent retry calls at 2");
            release.countDown();
            for (var c : calls) assertTrue(c.get(10, TimeUnit.SECONDS).status() < 300);
        }
    }

    @Test
    void invalidLimitValuesFailStartup() {
        reset(1);
        for (var bad : new String[] {"0", "-1", "abc", "5000"}) {
            var e = assertThrows(IllegalStateException.class,
                    () -> Server.make().env(Map.of("BLADE_MAX_JOBS_PER_USER", bad)).startAndDrop(new BlockingJobs()).close());
            assertTrue(e.getMessage().contains("BLADE_MAX_JOBS_PER_USER"), e.getMessage());
        }
        for (var bad : new String[] {"0", "-5", "nope", "99999"}) {
            var e = assertThrows(IllegalStateException.class,
                    () -> Server.make().env(Map.of("BLADE_MAX_JOBS_CONCURRENT", bad)).startAndDrop(new BlockingJobs()).close());
            assertTrue(e.getMessage().contains("BLADE_MAX_JOBS_CONCURRENT"), e.getMessage());
        }
        assertFalse(false);
    }
}
