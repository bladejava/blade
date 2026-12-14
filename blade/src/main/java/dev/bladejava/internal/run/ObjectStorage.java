package dev.bladejava.internal.run;

import dev.bladejava.Problem;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure-JDK S3-compatible object storage client using AWS Signature Version 4 (path-style requests and presigned URLs).
 * Compatible with Cloudflare R2, AWS S3, Aliyun OSS, and MinIO with zero external SDK dependencies.
 */
public final class ObjectStorage {
    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String SERVICE = "s3";
    private static final String TERMINATOR = "aws4_request";
    private static final String UNSIGNED_PAYLOAD = "UNSIGNED-PAYLOAD";
    private static final String EMPTY_SHA256 = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final long MAX_PRESIGN_SECONDS = 7L * 24 * 3600;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);
    private static final HexFormat LOWER_HEX = HexFormat.of();
    private static final HexFormat UPPER_HEX = HexFormat.of().withUpperCase();

    /** S3/R2 configuration resolved from environment variables or {@code /blade} settings. */
    public record Config(
            String endpoint,
            String bucket,
            String region,
            String accessKeyId,
            String secretAccessKey,
            Optional<String> publicUrl) {}

    /** Thrown when an object key does not exist in the bucket (HTTP 404). */
    public static final class NotFound extends RuntimeException {
        public NotFound(String key) {
            super("Object '" + key + "' not found in object storage");
        }
    }

    private final SettingsStore settings;
    private final Clock clock;
    private final HttpClient http;

    public ObjectStorage(SettingsStore settings) {
        this(settings, Clock.systemUTC());
    }

    ObjectStorage(SettingsStore settings, Clock clock) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** Returns the active S3/R2 configuration when endpoint, bucket, access key, and secret key are all set. */
    public Optional<Config> config() {
        String endpoint = trimTrailingSlashes(settings.bladeString("s3Endpoint", "").strip());
        String bucket = settings.bladeString("s3Bucket", "").strip();
        String accessKeyId = settings.bladeString("s3AccessKeyId", "").strip();
        String secretAccessKey = settings.bladeString("s3SecretAccessKey", "").strip();
        if (endpoint.isEmpty() || bucket.isEmpty() || accessKeyId.isEmpty() || secretAccessKey.isEmpty()) {
            return Optional.empty();
        }
        String region = settings.bladeString("s3Region", "auto").strip();
        if (region.isEmpty()) region = "auto";
        String pub = trimTrailingSlashes(settings.bladeString("s3PublicUrl", "").strip());
        return Optional.of(new Config(endpoint, bucket, region, accessKeyId, secretAccessKey,
                pub.isEmpty() ? Optional.empty() : Optional.of(pub)));
    }

    public boolean isConfigured() {
        return config().isPresent();
    }

    /** Uploads raw bytes to the bucket using a SigV4-signed path-style PUT request. */
    public void put(String key, String contentType, byte[] bytes) {
        var cfg = requireConfig();
        byte[] payload = bytes == null ? new byte[0] : bytes;
        String cleanType = contentType == null || contentType.isBlank() ? "application/octet-stream" : contentType.strip();
        var request = buildSignedRequest(cfg, "PUT", key, Optional.of(cleanType), payload, clock.instant());
        var response = send(request, "PUT", key);
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Object storage PUT failed (HTTP " + response.statusCode() + ") for key '" + key + "'");
        }
    }

    /**
     * Downloads raw bytes from the bucket using a SigV4-signed path-style GET request. A presigned upload may be up to 5 GB,
     * so an object larger than {@link FilesStore#MAX_FILE_BYTES} is refused instead of read into memory.
     */
    public byte[] get(String key) {
        var cfg = requireConfig();
        var request = buildSignedRequest(cfg, "GET", key, Optional.empty(), null, clock.instant());
        var response = send(request, "GET", key, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() == 404) throw new NotFound(key);
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Object storage GET failed (HTTP " + response.statusCode() + ") for key '" + key + "'");
            }
            if (response.headers().firstValueAsLong("Content-Length").orElse(0) > FilesStore.MAX_FILE_BYTES) throw tooLarge();
            var bytes = body.readNBytes(FilesStore.MAX_FILE_BYTES + 1);
            if (bytes.length > FilesStore.MAX_FILE_BYTES) throw tooLarge();
            return bytes;
        } catch (IOException e) {
            throw new IllegalStateException("Object storage GET failed for key '" + key + "': " + e.getMessage(), e);
        }
    }

    private static Problem tooLarge() {
        return new Problem("This file is larger than 25 MB, so it is not read into memory. Hand out its url instead.");
    }

    /** Deletes an object from the bucket using a SigV4-signed path-style DELETE request (404 treated as idempotent success). */
    public void delete(String key) {
        var cfg = requireConfig();
        var request = buildSignedRequest(cfg, "DELETE", key, Optional.empty(), null, clock.instant());
        var response = send(request, "DELETE", key);
        if (response.statusCode() == 404) return;
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Object storage DELETE failed (HTTP " + response.statusCode() + ") for key '" + key + "'");
        }
    }

    /** Generates a SigV4 presigned PUT URL bound to exact {@code Content-Length} and {@code Content-Type}. */
    public String presignPut(String key, String contentType, long contentLength, Duration ttl) {
        if (contentLength < 0) throw new IllegalArgumentException("contentLength must not be negative");
        var cfg = requireConfig();
        Optional<String> type = contentType == null || contentType.isBlank()
                ? Optional.empty() : Optional.of(contentType.strip());
        return presign(cfg, "PUT", key, type, OptionalLong.of(contentLength), ttl, clock.instant());
    }

    /** Generates a SigV4 presigned GET URL for temporary private file download. */
    public String presignGet(String key, Duration ttl) {
        var cfg = requireConfig();
        return presign(cfg, "GET", key, Optional.empty(), OptionalLong.empty(), ttl, clock.instant());
    }

    /** Returns the long-lived public CDN URL when {@code S3_PUBLIC_URL} is configured. */
    public Optional<String> publicUrl(String key) {
        return config().flatMap(cfg -> publicUrl(cfg, key));
    }

    static Optional<String> publicUrl(Config cfg, String key) {
        return cfg.publicUrl().map(base -> base + "/" + uriEncode(stripLeadingSlashes(key), false));
    }

    // ---- AWS Signature Version 4

    static HttpRequest buildSignedRequest(Config cfg, String method, String key, Optional<String> contentType, byte[] body, Instant now) {
        var ep = parseEndpoint(cfg.endpoint());
        String canonicalUri = canonicalUri(ep.basePath(), cfg.bucket(), key);
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String scope = credentialScope(dateStamp, cfg.region());
        String payloadHash = body == null || body.length == 0 ? EMPTY_SHA256 : sha256Hex(body);

        var canonicalHeaderMap = new TreeMap<String, String>();
        canonicalHeaderMap.put("host", ep.hostHeader());
        canonicalHeaderMap.put("x-amz-content-sha256", payloadHash);
        canonicalHeaderMap.put("x-amz-date", amzDate);
        contentType.ifPresent(ct -> canonicalHeaderMap.put("content-type", ct));

        String canonicalHeaders = formatCanonicalHeaders(canonicalHeaderMap);
        String signedHeaders = String.join(";", canonicalHeaderMap.keySet());
        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + payloadHash;

        String stringToSign = ALGORITHM + "\n"
                + amzDate + "\n"
                + scope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String signature = LOWER_HEX.formatHex(hmacSha256(signingKey(cfg.secretAccessKey(), dateStamp, cfg.region()), stringToSign));
        String authorization = ALGORITHM
                + " Credential=" + cfg.accessKeyId() + "/" + scope
                + ", SignedHeaders=" + signedHeaders
                + ", Signature=" + signature;

        var builder = HttpRequest.newBuilder(URI.create(ep.origin() + canonicalUri))
                .timeout(REQUEST_TIMEOUT)
                .header("X-Amz-Date", amzDate)
                .header("X-Amz-Content-Sha256", payloadHash)
                .header("Authorization", authorization);
        contentType.ifPresent(ct -> builder.header("Content-Type", ct));

        HttpRequest.BodyPublisher publisher = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body);
        return builder.method(method, publisher).build();
    }

    static String presign(Config cfg, String method, String key, Optional<String> contentType, OptionalLong contentLength, Duration ttl, Instant now) {
        var ep = parseEndpoint(cfg.endpoint());
        String canonicalUri = canonicalUri(ep.basePath(), cfg.bucket(), key);
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String scope = credentialScope(dateStamp, cfg.region());
        long expires = Math.clamp(ttl == null ? 900L : ttl.toSeconds(), 1L, MAX_PRESIGN_SECONDS);

        var canonicalHeaderMap = new TreeMap<String, String>();
        canonicalHeaderMap.put("host", ep.hostHeader());
        contentLength.ifPresent(len -> canonicalHeaderMap.put("content-length", Long.toString(len)));
        contentType.ifPresent(ct -> canonicalHeaderMap.put("content-type", ct));
        String canonicalHeaders = formatCanonicalHeaders(canonicalHeaderMap);
        String signedHeaders = String.join(";", canonicalHeaderMap.keySet());

        var queryParams = new TreeMap<String, String>();
        queryParams.put("X-Amz-Algorithm", ALGORITHM);
        queryParams.put("X-Amz-Credential", cfg.accessKeyId() + "/" + scope);
        queryParams.put("X-Amz-Date", amzDate);
        queryParams.put("X-Amz-Expires", Long.toString(expires));
        queryParams.put("X-Amz-SignedHeaders", signedHeaders);

        String canonicalQuery = queryParams.entrySet().stream()
                .map(e -> uriEncode(e.getKey(), true) + "=" + uriEncode(e.getValue(), true))
                .collect(Collectors.joining("&"));

        String canonicalRequest = method + "\n"
                + canonicalUri + "\n"
                + canonicalQuery + "\n"
                + canonicalHeaders + "\n"
                + signedHeaders + "\n"
                + UNSIGNED_PAYLOAD;

        String stringToSign = ALGORITHM + "\n"
                + amzDate + "\n"
                + scope + "\n"
                + sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8));
        String signature = LOWER_HEX.formatHex(hmacSha256(signingKey(cfg.secretAccessKey(), dateStamp, cfg.region()), stringToSign));

        return ep.origin() + canonicalUri + "?" + canonicalQuery + "&X-Amz-Signature=" + signature;
    }

    private record Endpoint(String origin, String hostHeader, String basePath) {}

    private static Endpoint parseEndpoint(String endpoint) {
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("S3_ENDPOINT is not a valid URI: " + endpoint, e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https") || uri.getHost() == null) {
            throw new IllegalStateException("S3_ENDPOINT must be an http:// or https:// URL: " + endpoint);
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        boolean defaultPort = port < 0 || (scheme.equals("http") && port == 80) || (scheme.equals("https") && port == 443);
        String hostHeader = defaultPort ? host : host + ":" + port;
        String basePath = trimTrailingSlashes(uri.getRawPath() == null ? "" : uri.getRawPath());
        return new Endpoint(scheme + "://" + hostHeader, hostHeader, basePath);
    }

    private static String canonicalUri(String basePath, String bucket, String key) {
        String cleanKey = stripLeadingSlashes(key);
        return (basePath.isEmpty() ? "" : basePath) + "/" + uriEncode(bucket, true) + "/" + uriEncode(cleanKey, false);
    }

    private static String credentialScope(String dateStamp, String region) {
        return dateStamp + "/" + region + "/" + SERVICE + "/" + TERMINATOR;
    }

    private static String formatCanonicalHeaders(Map<String, String> sortedHeaders) {
        var sb = new StringBuilder();
        for (var entry : sortedHeaders.entrySet()) {
            sb.append(entry.getKey()).append(':').append(collapseSpaces(entry.getValue())).append('\n');
        }
        return sb.toString();
    }

    private static String collapseSpaces(String value) {
        return value.strip().replaceAll(" +", " ");
    }

    private static byte[] signingKey(String secretAccessKey, String dateStamp, String region) {
        byte[] kDate = hmacSha256(("AWS4" + secretAccessKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, SERVICE);
        return hmacSha256(kService, TERMINATOR);
    }

    static String sha256Hex(byte[] data) {
        try {
            return LOWER_HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError("Every Java has SHA-256", e);
        }
    }

    static byte[] hmacSha256(byte[] key, String message) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new AssertionError("Every Java has HmacSHA256", e);
        }
    }

    /** AWS SigV4 RFC 3986 URI encoding (unreserved: A-Z a-z 0-9 - _ . ~; uppercase %XX). */
    static String uriEncode(String input, boolean encodeSlash) {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        var sb = new StringBuilder(bytes.length + 16);
        for (byte raw : bytes) {
            int b = raw & 0xFF;
            if ((b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9')
                    || b == '_' || b == '-' || b == '~' || b == '.') {
                sb.append((char) b);
            } else if (b == '/' && !encodeSlash) {
                sb.append('/');
            } else {
                sb.append('%');
                UPPER_HEX.toHexDigits(sb, raw);
            }
        }
        return sb.toString();
    }

    private Config requireConfig() {
        return config().orElseThrow(() -> new IllegalStateException(
                "Object storage is not configured (set S3_ENDPOINT, S3_BUCKET, S3_ACCESS_KEY_ID, S3_SECRET_ACCESS_KEY)"));
    }

    private HttpResponse<byte[]> send(HttpRequest request, String method, String key) {
        return send(request, method, key, HttpResponse.BodyHandlers.ofByteArray());
    }

    private <T> HttpResponse<T> send(HttpRequest request, String method, String key, HttpResponse.BodyHandler<T> handler) {
        try {
            return http.send(request, handler);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Object storage " + method + " interrupted for key '" + key + "'", e);
        } catch (IOException e) {
            throw new IllegalStateException("Object storage " + method + " failed for key '" + key + "': " + e.getMessage(), e);
        }
    }

    private static String trimTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') end--;
        return value.substring(0, end);
    }

    private static String stripLeadingSlashes(String value) {
        int start = 0;
        while (start < value.length() && value.charAt(start) == '/') start++;
        return value.substring(start);
    }
}
