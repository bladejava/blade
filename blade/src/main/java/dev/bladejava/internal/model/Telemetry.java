package dev.bladejava.internal.model;

import java.lang.System.Logger.Level;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Zero-dependency OpenTelemetry OTLP/HTTP JSON trace exporter ({@code POST <endpoint>/v1/traces}).
 * When {@code OTEL_EXPORTER_OTLP_ENDPOINT} is not configured, {@link #create} returns {@code null} for zero overhead.
 */
public final class Telemetry implements AutoCloseable {
    private static final int MAX_QUEUE = 4096;
    private static final int BATCH_SIZE = 128;
    private static final int TRIGGER_BATCH = 16;
    private static final long FLUSH_INTERVAL_MS = 200;

    public static final int KIND_INTERNAL = 1;
    public static final int KIND_SERVER = 2;
    public static final int KIND_CLIENT = 3;

    public static final int STATUS_OK = 1;
    public static final int STATUS_ERROR = 2;

    public record SpanContext(String traceId, String spanId) {}

    public static final ScopedValue<SpanContext> SPAN = ScopedValue.newInstance();

    private final URI tracesUri;
    private final String serviceName;
    private final String serviceVersion;
    private final HttpClient http;
    private final ConcurrentLinkedQueue<Map<String, Object>> queue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();
    private final Semaphore signal = new Semaphore(0);
    private final Thread worker;
    private volatile boolean closed;

    private Telemetry(URI tracesUri, String serviceName, String serviceVersion) {
        this.tracesUri = tracesUri;
        this.serviceName = serviceName;
        this.serviceVersion = serviceVersion;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.worker = Thread.ofPlatform().daemon().name("blade-otel").start(this::run);
    }

    public static Telemetry create(Optional<URI> endpoint, String serviceName, String serviceVersion) {
        if (endpoint == null || endpoint.isEmpty()) return null;
        String raw = endpoint.get().toString();
        if (raw.isBlank()) return null;
        String clean = raw.endsWith("/") ? raw.substring(0, raw.length() - 1) : raw;
        URI uri = clean.endsWith("/v1/traces") ? URI.create(clean) : URI.create(clean + "/v1/traces");
        return new Telemetry(uri, serviceName, serviceVersion);
    }

    public static SpanContext currentSpan() {
        return SPAN.isBound() ? SPAN.get() : null;
    }

    public static SpanContext parseTraceparent(String header) {
        if (header == null) return null;
        var parts = header.strip().split("-");
        if (parts.length < 3 || parts[1].length() != 32 || parts[2].length() != 16) return null;
        if (!isHex(parts[1]) || !isHex(parts[2])) return null;
        if (parts[1].equals("00000000000000000000000000000000") || parts[2].equals("0000000000000000")) return null;
        return new SpanContext(parts[1], parts[2]);
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        }
        return true;
    }

    public static SpanContext newChildOrRoot(SpanContext parent) {
        String traceId = parent != null ? parent.traceId() : randomHex(16);
        return new SpanContext(traceId, randomHex(8));
    }

    private static String randomHex(int bytes) {
        byte[] buf = new byte[bytes];
        ThreadLocalRandom.current().nextBytes(buf);
        return HexFormat.of().formatHex(buf);
    }

    public static long epochNanosNow() {
        var now = Instant.now();
        return now.getEpochSecond() * 1_000_000_000L + now.getNano();
    }

    public static Map<String, Object> strAttr(String key, String value) {
        return JsonCodec.object("key", key, "value", JsonCodec.object("stringValue", value));
    }

    public static Map<String, Object> intAttr(String key, long value) {
        return JsonCodec.object("key", key, "value", JsonCodec.object("intValue", String.valueOf(value)));
    }

    public static final class ActiveSpan {
        private final Telemetry telemetry;
        public final SpanContext context;
        private final String parentSpanId;
        private final String name;
        private final int kind;
        private final long startEpochNanos;
        private final long startMonoNanos;
        private final List<Map<String, Object>> attributes;
        private int status = STATUS_OK;

        private ActiveSpan(Telemetry telemetry, SpanContext context, String parentSpanId, String name, int kind,
                           List<Map<String, Object>> attributes) {
            this.telemetry = telemetry;
            this.context = context;
            this.parentSpanId = parentSpanId;
            this.name = name;
            this.kind = kind;
            this.startEpochNanos = epochNanosNow();
            this.startMonoNanos = System.nanoTime();
            this.attributes = attributes;
        }

        public void attr(String key, String value) {
            if (value != null) attributes.add(strAttr(key, value));
        }

        public void attr(String key, long value) {
            attributes.add(intAttr(key, value));
        }

        public void error() {
            this.status = STATUS_ERROR;
        }

        public void end() {
            long endEpochNanos = startEpochNanos + Math.max(1L, System.nanoTime() - startMonoNanos);
            var span = new LinkedHashMap<String, Object>();
            span.put("traceId", context.traceId());
            span.put("spanId", context.spanId());
            if (parentSpanId != null) span.put("parentSpanId", parentSpanId);
            span.put("name", name);
            span.put("kind", kind);
            span.put("startTimeUnixNano", String.valueOf(startEpochNanos));
            span.put("endTimeUnixNano", String.valueOf(endEpochNanos));
            span.put("attributes", attributes);
            span.put("status", JsonCodec.object("code", status));
            telemetry.enqueue(span);
        }
    }

    public ActiveSpan startSpan(String name, int kind, SpanContext parent, List<Map<String, Object>> attributes) {
        var ctx = newChildOrRoot(parent);
        return new ActiveSpan(this, ctx, parent != null ? parent.spanId() : null, name, kind, attributes);
    }

    public void recordSpan(String name, int kind, SpanContext parent, long startEpochNanos, long durationMs,
                    List<Map<String, Object>> attributes, boolean ok) {
        var ctx = newChildOrRoot(parent);
        long endEpochNanos = startEpochNanos + Math.max(1L, durationMs) * 1_000_000L;
        var span = new LinkedHashMap<String, Object>();
        span.put("traceId", ctx.traceId());
        span.put("spanId", ctx.spanId());
        if (parent != null) span.put("parentSpanId", parent.spanId());
        span.put("name", name);
        span.put("kind", kind);
        span.put("startTimeUnixNano", String.valueOf(startEpochNanos));
        span.put("endTimeUnixNano", String.valueOf(endEpochNanos));
        span.put("attributes", attributes);
        span.put("status", JsonCodec.object("code", ok ? STATUS_OK : STATUS_ERROR));
        enqueue(span);
    }

    public static ActiveSpan startSql(Telemetry telemetry, String sql) {
        if (telemetry == null || !SPAN.isBound()) return null;
        var attrs = new ArrayList<Map<String, Object>>(2);
        attrs.add(strAttr("db.system", "postgresql"));
        attrs.add(strAttr("db.statement", compact(sql)));
        return telemetry.startSpan("SQL " + sqlOp(sql), KIND_CLIENT, SPAN.get(), attrs);
    }

    private static String sqlOp(String sql) {
        if (sql == null) return "query";
        String stripped = sql.stripLeading();
        int sp = stripped.indexOf(' ');
        String first = (sp > 0 ? stripped.substring(0, sp) : stripped).toLowerCase(java.util.Locale.ROOT);
        return first.isEmpty() ? "query" : first;
    }

    private static String compact(String sql) {
        if (sql == null) return "";
        String oneLine = sql.replaceAll("\\s+", " ").strip();
        return oneLine.length() > 500 ? oneLine.substring(0, 500) : oneLine;
    }

    private void enqueue(Map<String, Object> span) {
        if (closed) return;
        if (size.get() >= MAX_QUEUE) return;
        queue.add(span);
        if (size.incrementAndGet() >= TRIGGER_BATCH) signal.release();
    }

    private void run() {
        while (!closed || !queue.isEmpty()) {
            try {
                if (signal.tryAcquire(FLUSH_INTERVAL_MS, TimeUnit.MILLISECONDS)) {
                    signal.drainPermits();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            flushAll();
        }
    }

    private void flushAll() {
        while (!queue.isEmpty()) {
            var batch = new ArrayList<Map<String, Object>>(BATCH_SIZE);
            for (int i = 0; i < BATCH_SIZE; i++) {
                var span = queue.poll();
                if (span == null) break;
                size.decrementAndGet();
                batch.add(span);
            }
            if (!batch.isEmpty()) sendBatch(batch);
        }
    }

    private void sendBatch(List<Map<String, Object>> spans) {
        var payload = JsonCodec.object("resourceSpans", List.of(JsonCodec.object(
                "resource", JsonCodec.object("attributes", List.of(
                        strAttr("service.name", serviceName),
                        strAttr("service.version", serviceVersion))),
                "scopeSpans", List.of(JsonCodec.object(
                        "scope", JsonCodec.object("name", "blade", "version", serviceVersion),
                        "spans", spans)))));
        try {
            var request = HttpRequest.newBuilder(tracesUri)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JsonCodec.print(payload), StandardCharsets.UTF_8))
                    .build();
            int status = http.send(request, BodyHandlers.discarding()).statusCode();
            if (status >= 400) {
                Logs.LOG.log(Level.WARNING, "OTLP endpoint answered {0}", status);
            }
        } catch (Exception e) {
            Logs.LOG.log(Level.WARNING, "OTLP endpoint cannot be reached: {0}", String.valueOf(e));
        }
    }

    @Override
    public void close() {
        closed = true;
        signal.release();
        try {
            worker.join(Duration.ofSeconds(3));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
