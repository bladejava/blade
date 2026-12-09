package dev.bladejava.test;

import dev.bladejava.Job;
import dev.bladejava.Problem;
import dev.bladejava.Settings;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies periodic deletion of expired DONE jobs (and steps) while strictly preserving all other states. */
class JobRetentionTest {

    record MissingKey(String apiKey) implements Settings {}

    static class RetentionApp {
        @Write(ADMIN)
        String finish(Job job, String label) {
            return job.save(this::echo, label);
        }

        @Write(ADMIN)
        String fail(Job job) {
            job.save(this::echo, "before-fail");
            throw new Problem("intentional failure");
        }

        @Write(ADMIN)
        String stuck(Job job) {
            return job.once(this::crash);
        }

        @Write(ADMIN)
        String asking(Job job) {
            return job.ask("Keep waiting?") ? "yes" : "no";
        }

        @Write(ADMIN)
        String sleeping(Job job) {
            job.sleep(Duration.ofDays(60));
            return "awake";
        }

        @Write(ADMIN)
        String listening(Job job) {
            return job.hear(Duration.ofDays(60)).orElse("none");
        }

        @Write(ADMIN)
        String unset(Job job) {
            return job.save(this::readSetting);
        }

        String echo(String label) {
            return label;
        }

        String crash() {
            throw new RuntimeException("boom");
        }

        String readSetting() {
            return Settings.get(MissingKey.class).apiKey();
        }
    }

    @Test
    void doneJobsAreDeletedAfterDefaultRetentionWhileOtherStatesAreNeverDeleted() throws Exception {
        var db = Server.make();
        try (var blade = db.startAndDrop(new RetentionApp())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());

            assertEquals("\"ok\"", admin.post("/api/retentionApp/finish", "{\"label\":\"ok\"}", "done-1").body());
            assertEquals(400, admin.post("/api/retentionApp/fail", "{}", "fail-1").status());
            assertEquals(202, admin.post("/api/retentionApp/stuck", "{}", "stuck-1").status());
            assertEquals(202, admin.post("/api/retentionApp/asking", "{}", "ask-1").status());
            assertEquals(202, admin.post("/api/retentionApp/sleeping", "{}", "sleep-1").status());
            assertEquals(202, admin.post("/api/retentionApp/listening", "{}", "listen-1").status());
            assertEquals(202, admin.post("/api/retentionApp/unset", "{}", "unset-1").status());

            // Wait until the stuck job settles into STUCK.
            awaitState(db.jdbc(), "stuck-1", "STUCK");
            awaitState(db.jdbc(), "unset-1", "UNSET");

            // At day 29: DONE job and its step still exist.
            blade.advance(Duration.ofDays(29));
            Thread.sleep(300);
            assertEquals(1, count(db.jdbc(), "select count(*)::int from blade_job where key = 'done-1'"));
            assertTrue(count(db.jdbc(), "select count(*)::int from blade_step s join blade_job j on j.id = s.job where j.key = 'done-1'") >= 1);

            // At day 31: DONE job and its steps are deleted!
            blade.advance(Duration.ofDays(2));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (count(db.jdbc(), "select count(*)::int from blade_job where key = 'done-1'") > 0) {
                assertTrue(System.nanoTime() < deadline, "DONE job was not purged after 30 days");
                Thread.sleep(50);
            }
            assertEquals(0, count(db.jdbc(), "select count(*)::int from blade_step where job not in (select id from blade_job)"),
                    "blade_step rows for deleted DONE job must also be deleted");

            // Counter-proof: FAILED, STUCK, ASKING, SLEEPING, LISTENING, UNSET are ALL preserved!
            assertEquals("FAILED", stateOf(db.jdbc(), "fail-1"));
            assertEquals("STUCK", stateOf(db.jdbc(), "stuck-1"));
            assertEquals("ASKING", stateOf(db.jdbc(), "ask-1"));
            assertEquals("SLEEPING", stateOf(db.jdbc(), "sleep-1"));
            assertEquals("LISTENING", stateOf(db.jdbc(), "listen-1"));
            assertEquals("UNSET", stateOf(db.jdbc(), "unset-1"));
        }
    }

    @Test
    void retentionDaysCanBeCustomizedOrDisabledAndInvalidValuesAreRefused() throws Exception {
        // Custom 7-day retention
        var customDb = Server.make().env(Map.of("BLADE_JOB_RETENTION_DAYS", "7"));
        try (var blade = customDb.startAndDrop(new RetentionApp())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            assertEquals("\"short\"", admin.post("/api/retentionApp/finish", "{\"label\":\"short\"}", "short-1").body());
            blade.advance(Duration.ofDays(6));
            Thread.sleep(250);
            assertEquals(1, count(customDb.jdbc(), "select count(*)::int from blade_job where key = 'short-1'"));
            blade.advance(Duration.ofDays(2));
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (count(customDb.jdbc(), "select count(*)::int from blade_job where key = 'short-1'") > 0) {
                assertTrue(System.nanoTime() < deadline, "DONE job was not purged after custom 7-day retention");
                Thread.sleep(50);
            }
        }

        // Retention disabled with 0
        var disabledDb = Server.make().env(Map.of("BLADE_JOB_RETENTION_DAYS", "0"));
        try (var blade = disabledDb.startAndDrop(new RetentionApp())) {
            var admin = new Client(blade.port(), Server.admin(blade.port()).orElseThrow());
            assertEquals("\"keep\"", admin.post("/api/retentionApp/finish", "{\"label\":\"keep\"}", "keep-1").body());
            blade.advance(Duration.ofDays(40));
            Thread.sleep(300);
            assertEquals(1, count(disabledDb.jdbc(), "select count(*)::int from blade_job where key = 'keep-1'"));
        }

        // Invalid value fails startup
        var e = assertThrows(IllegalStateException.class,
                () -> Server.make().env(Map.of("BLADE_JOB_RETENTION_DAYS", "-1")).startAndDrop(new RetentionApp()).close());
        assertTrue(e.getMessage().contains("BLADE_JOB_RETENTION_DAYS"), e.getMessage());
    }

    private static int count(String jdbc, String sql) throws Exception {
        try (var conn = DriverManager.getConnection(jdbc); var st = conn.createStatement(); var rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static String stateOf(String jdbc, String key) throws Exception {
        try (var conn = DriverManager.getConnection(jdbc);
             var ps = conn.prepareStatement("select state from blade_job where key = ?")) {
            ps.setString(1, key);
            try (var rs = ps.executeQuery()) {
                assertTrue(rs.next(), "Job " + key + " must still exist");
                return rs.getString(1);
            }
        }
    }

    private static void awaitState(String jdbc, String key, String expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!expected.equals(stateOf(jdbc, key))) {
            assertTrue(System.nanoTime() < deadline, "Timed out waiting for " + key + " -> " + expected);
            Thread.sleep(50);
        }
    }
}
