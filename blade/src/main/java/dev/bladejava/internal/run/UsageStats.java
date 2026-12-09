package dev.bladejava.internal.run;

import dev.bladejava.internal.data.Database;
import dev.bladejava.internal.data.Sql;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Read-only aggregation queries over {@code blade_model_call} for AI usage and billing views.
 */
public final class UsageStats {
    public static final int DEFAULT_TOP_USERS = 10;

    /** Per-model usage breakdown within a time window. */
    public record ModelUsage(
            String model,
            long calls,
            long inputTokens,
            long outputTokens,
            long totalDurationMs,
            long uniqueUsers) {
        public long totalTokens() {
            return inputTokens + outputTokens;
        }
    }

    /** Per-user usage breakdown for top consumers within a time window. */
    public record UserUsage(
            long person,
            String name,
            Optional<String> email,
            boolean guest,
            long calls,
            long inputTokens,
            long outputTokens,
            long totalDurationMs) {
        public long totalTokens() {
            return inputTokens + outputTokens;
        }
    }

    /** Overall AI call and token summary with per-model and top-user breakdowns. */
    public record DailySummary(
            Instant since,
            Instant until,
            long totalCalls,
            long totalInputTokens,
            long totalOutputTokens,
            long totalDurationMs,
            long uniqueUsers,
            List<ModelUsage> byModel,
            List<UserUsage> topUsers) {
        public long totalTokens() {
            return totalInputTokens + totalOutputTokens;
        }
    }

    private record Totals(
            long totalCalls,
            long totalInputTokens,
            long totalOutputTokens,
            long totalDurationMs,
            long uniqueUsers) {}

    private UsageStats() {}

    /** Aggregates model calls over the last 24 hours (using the database clock). */
    public static DailySummary dailySummary(Database database) throws Exception {
        return summary(database, Duration.ofHours(24), DEFAULT_TOP_USERS);
    }

    /** Aggregates model calls since today's UTC midnight (aligned with {@code MODEL_TOKENS_PER_DAY}). */
    public static DailySummary todaySummary(Database database) throws Exception {
        Objects.requireNonNull(database, "database");
        return database.read(() -> {
            var now = Sql.list(Instant.class, "select now()").getFirst();
            return querySince(now.truncatedTo(ChronoUnit.DAYS), now, DEFAULT_TOP_USERS);
        });
    }

    /** Aggregates model calls over the given trailing duration (using the database clock). */
    public static DailySummary summary(Database database, Duration window, int topLimit) throws Exception {
        Objects.requireNonNull(database, "database");
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("window must be positive");
        }
        int limit = Math.max(1, topLimit);
        return database.read(() -> {
            var now = Sql.list(Instant.class, "select now()").getFirst();
            return querySince(now.minus(window), now, limit);
        });
    }

    private static DailySummary querySince(Instant since, Instant until, int topLimit) {
        var sinceText = since.toString();
        var totals = Sql.list(Totals.class, """
                select count(*)::bigint as total_calls,
                       coalesce(sum(input_tokens), 0)::bigint as total_input_tokens,
                       coalesce(sum(output_tokens), 0)::bigint as total_output_tokens,
                       coalesce(sum(duration_ms), 0)::bigint as total_duration_ms,
                       count(distinct person)::bigint as unique_users
                from blade_model_call
                where created_at >= ?::timestamptz""", sinceText).getFirst();

        var byModel = Sql.list(ModelUsage.class, """
                select model,
                       count(*)::bigint as calls,
                       coalesce(sum(input_tokens), 0)::bigint as input_tokens,
                       coalesce(sum(output_tokens), 0)::bigint as output_tokens,
                       coalesce(sum(duration_ms), 0)::bigint as total_duration_ms,
                       count(distinct person)::bigint as unique_users
                from blade_model_call
                where created_at >= ?::timestamptz
                group by model
                order by (coalesce(sum(input_tokens), 0) + coalesce(sum(output_tokens), 0)) desc, count(*) desc, model asc""",
                sinceText);

        var topUsers = Sql.list(UserUsage.class, """
                select c.person,
                       coalesce(nullif(u.name, ''), case when bool_or(c.guest) then 'Guest #' || c.person else 'User #' || c.person end) as name,
                       u.email,
                       bool_or(c.guest) as guest,
                       count(*)::bigint as calls,
                       coalesce(sum(c.input_tokens), 0)::bigint as input_tokens,
                       coalesce(sum(c.output_tokens), 0)::bigint as output_tokens,
                       coalesce(sum(c.duration_ms), 0)::bigint as total_duration_ms
                from blade_model_call c
                left join blade_user u on u.id = c.person
                where c.created_at >= ?::timestamptz and c.person is not null
                group by c.person, u.name, u.email
                order by (coalesce(sum(c.input_tokens), 0) + coalesce(sum(c.output_tokens), 0)) desc, count(*) desc, c.person asc
                limit ?::int""", sinceText, topLimit);

        return new DailySummary(
                since,
                until,
                totals.totalCalls(),
                totals.totalInputTokens(),
                totals.totalOutputTokens(),
                totals.totalDurationMs(),
                totals.uniqueUsers(),
                List.copyOf(byModel),
                List.copyOf(topUsers));
    }
}
