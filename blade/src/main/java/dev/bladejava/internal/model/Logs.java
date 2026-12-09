package dev.bladejava.internal.model;

import dev.bladejava.User;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.logging.ConsoleHandler;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Structured single-line stdout logging with {@link ScopedValue} context ({@code request}, {@code user}, {@code job}),
 * slow SQL logging, and a {@link java.util.logging.Formatter} shared by {@link System.Logger} and SLF4J.
 */
public final class Logs {
    public static final System.Logger LOG = System.getLogger("blade");

    public static String failed(String what, Throwable e) {
        LOG.log(System.Logger.Level.ERROR, what + " failed", e);
        return "Something went wrong. The program's log has the details.";
    }

    public record Config(boolean online, Duration slowSqlThreshold) {
        public static final Config DEFAULT = new Config(false, Duration.ofMillis(500));
    }

    public static final class Context {
        public static final Context EMPTY = new Context(Optional.empty(), -1L, () -> -1L, null);

        public final Optional<String> request;
        public final AtomicLong user;
        public final LongSupplier job;
        private final AtomicLong jobSlot;

        private Context(Optional<String> request, long userId, LongSupplier job, AtomicLong jobSlot) {
            this.request = request;
            this.user = new AtomicLong(userId);
            this.job = job;
            this.jobSlot = jobSlot;
        }
    }

    public static final ScopedValue<Context> CONTEXT = ScopedValue.newInstance();
    public static final ScopedValue<Config> CONFIG = ScopedValue.newInstance();

    private static volatile Config fallbackConfig = Config.DEFAULT;
    private static final AtomicBoolean INSTALLED = new AtomicBoolean();

    private Logs() {}

    public static void configure(boolean online, Duration slowSqlThreshold) {
        fallbackConfig = new Config(online, slowSqlThreshold == null ? Duration.ofMillis(500) : slowSqlThreshold);
    }

    public static Config config() {
        return CONFIG.isBound() ? CONFIG.get() : fallbackConfig;
    }

    public static boolean isOnline() {
        return config().online();
    }

    public static void install() {
        if (!INSTALLED.compareAndSet(false, true)) return;
        var root = Logger.getLogger("");
        for (var handler : root.getHandlers()) {
            if (handler instanceof ConsoleHandler) root.removeHandler(handler);
        }
        root.addHandler(new StdoutHandler());
    }

    public static Context current() {
        return CONTEXT.isBound() ? CONTEXT.get() : Context.EMPTY;
    }

    public static Context requestContext(String requestId) {
        var jobSlot = new AtomicLong(-1L);
        return new Context(Optional.ofNullable(requestId), -1L, jobSlot::get, jobSlot);
    }

    public static Context jobContext(LongSupplier jobId, Optional<User> user) {
        return new Context(Optional.empty(), user.map(User::id).orElse(-1L), jobId, null);
    }

    public static Context userContext(Optional<User> user) {
        var cur = current();
        return new Context(cur.request, user.map(User::id).orElse(-1L), cur.job, cur.jobSlot);
    }

    public static void setUser(Optional<User> user) {
        if (CONTEXT.isBound() && CONTEXT.get() != Context.EMPTY) {
            CONTEXT.get().user.set(user.map(User::id).orElse(-1L));
        }
    }

    public static void setJob(long jobId) {
        if (jobId > 0 && CONTEXT.isBound() && CONTEXT.get().jobSlot != null) {
            CONTEXT.get().jobSlot.set(jobId);
        }
    }

    public static Optional<String> requestId() {
        return current().request;
    }

    public static Long userIdOrNull() {
        long id = current().user.get();
        return id > 0 ? id : null;
    }

    public static Long jobIdOrNull() {
        long id = current().job.getAsLong();
        return id > 0 ? id : null;
    }

    public static void httpRequest(String method, String path, int status, long durationMs) {
        String level = status >= 500 ? "SEVERE" : "INFO";
        if (isOnline()) {
            var row = baseJson(Instant.now(), level, "request");
            row.put("method", method);
            row.put("path", path);
            row.put("status", status);
            row.put("durationMs", durationMs);
            System.out.println(JsonCodec.print(row));
        } else {
            System.out.println(Instant.now() + " " + level + " request " + method + " " + path + " " + status + " " + durationMs + "ms" + contextSuffix());
        }
    }

    public static void step(String action, String stepName, String stepKind, int position, String state, long durationMs) {
        String level = "problem".equals(state) ? "WARNING" : "INFO";
        if (isOnline()) {
            var row = baseJson(Instant.now(), level, "step");
            row.put("action", action);
            row.put("step", stepName);
            row.put("stepKind", stepKind);
            row.put("position", position);
            row.put("state", state);
            row.put("durationMs", durationMs);
            System.out.println(JsonCodec.print(row));
        } else {
            System.out.println(Instant.now() + " " + level + " step " + action + "/" + stepName + " (" + stepKind + " #" + position + " -> " + state + ") "
                    + durationMs + "ms" + contextSuffix());
        }
    }

    public static void slowSql(boolean online, String sql, long durationMs) {
        String compact = compactSql(sql);
        if (online || isOnline()) {
            var row = baseJson(Instant.now(), "WARNING", "slow_sql");
            row.put("durationMs", durationMs);
            row.put("sql", compact);
            System.out.println(JsonCodec.print(row));
        } else {
            System.out.println(Instant.now() + " WARNING slow_sql " + durationMs + "ms sql=\"" + compact + "\"" + contextSuffix());
        }
    }

    private static LinkedHashMap<String, Object> baseJson(Instant time, String level, String kind) {
        var row = new LinkedHashMap<String, Object>();
        row.put("time", time.toString());
        row.put("level", level);
        row.put("kind", kind);
        row.put("request", requestId().orElse(null));
        row.put("user", userIdOrNull());
        row.put("job", jobIdOrNull());
        return row;
    }

    private static String contextSuffix() {
        var req = requestId().orElse("-");
        var usr = userIdOrNull();
        var jb = jobIdOrNull();
        return " request=" + req + " user=" + (usr != null ? usr : "-") + " job=" + (jb != null ? jb : "-");
    }

    private static String compactSql(String sql) {
        if (sql == null) return "";
        String oneLine = sql.replaceAll("\\s+", " ").strip();
        return oneLine.length() > 500 ? oneLine.substring(0, 500) : oneLine;
    }

    public static String stackTrace(Throwable error, int maxLen) {
        var sw = new StringWriter();
        error.printStackTrace(new PrintWriter(sw));
        String full = sw.toString().stripTrailing();
        return full.length() > maxLen ? full.substring(0, maxLen) : full;
    }

    /** Formats {@link java.util.logging.LogRecord} (including {@link System.Logger} and SLF4J via slf4j-jdk14) with {@code request}, {@code user}, {@code job}. */
    public static final class ContextFormatter extends Formatter {
        @Override
        public String format(LogRecord record) {
            Instant time = record.getInstant() != null ? record.getInstant() : Instant.now();
            String level = record.getLevel() != null ? record.getLevel().getName() : "INFO";
            String logger = record.getLoggerName() != null ? record.getLoggerName() : "";
            String message = formatMessage(record);
            if (message == null) message = "";

            if (isOnline()) {
                var row = baseJson(time, level, "log");
                row.put("logger", logger);
                row.put("message", message);
                if (record.getThrown() != null) {
                    row.put("error", stackTrace(record.getThrown(), 4000));
                }
                return JsonCodec.print(row) + System.lineSeparator();
            }

            var sb = new StringBuilder();
            sb.append(time).append(' ').append(level).append(" [").append(logger).append("] ").append(message)
                    .append(contextSuffix()).append(System.lineSeparator());
            if (record.getThrown() != null) {
                sb.append(stackTrace(record.getThrown(), 4000)).append(System.lineSeparator());
            }
            return sb.toString();
        }
    }

    private static final class StdoutHandler extends Handler {
        public StdoutHandler() {
            setFormatter(new ContextFormatter());
            setLevel(Level.ALL);
        }

        @Override
        public void publish(LogRecord record) {
            if (!isLoggable(record)) return;
            System.out.print(getFormatter().format(record));
        }

        @Override
        public void flush() {
            System.out.flush();
        }

        @Override
        public void close() {}
    }
}
