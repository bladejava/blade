package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.run.UsageStats;
import java.sql.DriverManager;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UsageStatsTest {
    public static class Ping {
        @Read(EVERYONE)
        public String ping() {
            return "ok";
        }
    }

    @Test
    void dailySummaryAggregatesByModelUniqueUsersAndTopConsumers() throws Exception {
        var server = Server.make();
        try {
            // Boot once to apply Blade's own tables.sql schema cleanly.
            try (var ignored = server.run(new Ping())) {}

            try (var database = new Database(server.url())) {
                // Empty table returns zeroed summary.
                var empty = UsageStats.dailySummary(database);
                assertEquals(0L, empty.totalCalls());
                assertEquals(0L, empty.totalInputTokens());
                assertEquals(0L, empty.totalOutputTokens());
                assertEquals(0L, empty.totalTokens());
                assertEquals(0L, empty.totalDurationMs());
                assertEquals(0L, empty.uniqueUsers());
                assertTrue(empty.byModel().isEmpty());
                assertTrue(empty.topUsers().isEmpty());

                long annId;
                long bobId;
                long guestId;
                try (var conn = DriverManager.getConnection(server.jdbc());
                     var st = conn.createStatement()) {
                    try (var rs = st.executeQuery(
                            "insert into blade_user(name, email) values('Ann', 'ann@example.com') returning id")) {
                        rs.next();
                        annId = rs.getLong(1);
                    }
                    try (var rs = st.executeQuery(
                            "insert into blade_user(name, email) values('Bob', 'bob@example.com') returning id")) {
                        rs.next();
                        bobId = rs.getLong(1);
                    }
                    try (var rs = st.executeQuery(
                            "insert into blade_user(name, guest) values('', true) returning id")) {
                        rs.next();
                        guestId = rs.getLong(1);
                    }

                    // Within past 24h:
                    // Ann calls claude twice and deepseek once (total 1500 + 350 = 1850 tokens)
                    st.execute("""
                            insert into blade_model_call(job, step_position, person, guest, model, input_tokens, output_tokens, duration_ms, created_at)
                            values
                              (10, 0, %d, false, 'claude-sonnet-4-5', 600, 200, 1200, now() - interval '2 hours'),
                              (10, 1, %d, false, 'claude-sonnet-4-5', 400, 100, 800,  now() - interval '1 hour'),
                              (11, 0, %d, false, 'deepseek/deepseek-chat', 500, 50, 450, now() - interval '30 minutes'),
                              (12, 0, %d, false, 'claude-sonnet-4-5', 300, 150, 900,  now() - interval '10 minutes'),
                              (13, 0, %d, true,  'deepseek/deepseek-chat', 100, 20, 250, now() - interval '5 minutes'),
                              (14, 0, null, false, 'gpt-5', 50, 25, 300, now() - interval '2 minutes'),
                              -- Outside 24h window: must be excluded
                              (9,  0, %d, false, 'claude-sonnet-4-5', 99999, 99999, 99999, now() - interval '30 hours')
                            """.formatted(annId, annId, annId, bobId, guestId, bobId));
                }

                var summary = UsageStats.dailySummary(database);
                assertTrue(summary.since().isBefore(summary.until()));
                assertEquals(6L, summary.totalCalls());
                assertEquals(1950L, summary.totalInputTokens());
                assertEquals(545L, summary.totalOutputTokens());
                assertEquals(2495L, summary.totalTokens());
                assertEquals(3900L, summary.totalDurationMs());
                // Distinct non-null users across all models: Ann, Bob, Guest (3, NOT 2+2=4)
                assertEquals(3L, summary.uniqueUsers());

                // Grouped by model, sorted by total tokens desc: claude (1750), deepseek (670), gpt-5 (75)
                assertEquals(3, summary.byModel().size());

                var claude = summary.byModel().get(0);
                assertEquals("claude-sonnet-4-5", claude.model());
                assertEquals(3L, claude.calls());
                assertEquals(1300L, claude.inputTokens());
                assertEquals(450L, claude.outputTokens());
                assertEquals(1750L, claude.totalTokens());
                assertEquals(2900L, claude.totalDurationMs());
                assertEquals(2L, claude.uniqueUsers());

                var deepseek = summary.byModel().get(1);
                assertEquals("deepseek/deepseek-chat", deepseek.model());
                assertEquals(2L, deepseek.calls());
                assertEquals(600L, deepseek.inputTokens());
                assertEquals(70L, deepseek.outputTokens());
                assertEquals(670L, deepseek.totalTokens());
                assertEquals(700L, deepseek.totalDurationMs());
                assertEquals(2L, deepseek.uniqueUsers());

                var gpt = summary.byModel().get(2);
                assertEquals("gpt-5", gpt.model());
                assertEquals(1L, gpt.calls());
                assertEquals(50L, gpt.inputTokens());
                assertEquals(25L, gpt.outputTokens());
                assertEquals(300L, gpt.totalDurationMs());
                assertEquals(0L, gpt.uniqueUsers());

                // Top users sorted by total tokens desc: Ann (1850), Bob (450), Guest (120)
                assertEquals(3, summary.topUsers().size());

                var top1 = summary.topUsers().get(0);
                assertEquals(annId, top1.person());
                assertEquals("Ann", top1.name());
                assertEquals(Optional.of("ann@example.com"), top1.email());
                assertFalse(top1.guest());
                assertEquals(3L, top1.calls());
                assertEquals(1500L, top1.inputTokens());
                assertEquals(350L, top1.outputTokens());
                assertEquals(1850L, top1.totalTokens());
                assertEquals(2450L, top1.totalDurationMs());

                var top2 = summary.topUsers().get(1);
                assertEquals(bobId, top2.person());
                assertEquals("Bob", top2.name());
                assertEquals(450L, top2.totalTokens());

                var top3 = summary.topUsers().get(2);
                assertEquals(guestId, top3.person());
                assertEquals("Guest #" + guestId, top3.name());
                assertTrue(top3.guest());
                assertEquals(120L, top3.totalTokens());

                // todaySummary (since UTC midnight) excludes the 30h-old row and includes recent calls.
                var today = UsageStats.todaySummary(database);
                assertTrue(today.totalCalls() >= 1L && today.totalCalls() <= 6L);
                assertTrue(today.totalTokens() < 99999L);
            }
        } finally {
            server.drop();
        }
    }
}
