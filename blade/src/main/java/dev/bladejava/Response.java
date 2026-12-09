package dev.bladejava;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * A response that is not JSON, such as XML, HTML, a download, or a redirect, returned by an action with a custom {@code path}.
 */
public final class Response {
    private final int status;
    private final String contentType;
    private final byte[] body;
    private final Map<String, String> headers;

    private Response(int status, String contentType, byte[] body, Map<String, String> headers) {
        this.status = status;
        this.contentType = contentType;
        this.body = body;
        this.headers = headers;
    }

    /** A 200 response with this media type and UTF-8 text body. */
    public static Response of(String type, String text) {
        Objects.requireNonNull(text, "Response text must not be null");
        return of(type, text.getBytes(StandardCharsets.UTF_8));
    }

    /** A 200 response with this media type and raw byte body. */
    public static Response of(String type, byte[] bytes) {
        Objects.requireNonNull(type, "Response type must not be null");
        Objects.requireNonNull(bytes, "Response bytes must not be null");
        if (type.isBlank()) throw new IllegalArgumentException("Response type must not be blank");
        checkHeaderValue("Content-Type", type);
        return new Response(200, type, bytes.clone(), Map.of());
    }

    /** A 302 redirect to this address. Chain {@link #status(int)} for 301, 303, 307, or 308. */
    public static Response redirect(String url) {
        Objects.requireNonNull(url, "Redirect url must not be null");
        if (url.isBlank()) throw new IllegalArgumentException("Redirect url must not be blank");
        checkHeaderValue("Location", url);
        return new Response(302, "", new byte[0], Map.of("Location", url));
    }

    /** Returns a copy of this response with the given HTTP status code (100..599). */
    public Response status(int code) {
        if (code < 100 || code > 599) throw new IllegalArgumentException("HTTP status must be from 100 to 599, got " + code);
        return new Response(code, contentType, body, headers);
    }

    /** Returns a copy of this response with the given header set. Rejects header names or values containing CR, LF, or NUL. */
    public Response header(String name, String value) {
        checkHeaderName(name);
        checkHeaderValue(name, value);
        var updated = new LinkedHashMap<String, String>();
        for (var entry : headers.entrySet()) {
            if (!entry.getKey().equalsIgnoreCase(name)) updated.put(entry.getKey(), entry.getValue());
        }
        updated.put(name, value);
        return new Response(status, contentType, body, Collections.unmodifiableMap(updated));
    }

    int statusCode() {
        return status;
    }

    String contentType() {
        return contentType;
    }

    byte[] bodyBytes() {
        return body.clone();
    }

    Map<String, String> headersMap() {
        return headers;
    }

    private static void checkHeaderName(String name) {
        Objects.requireNonNull(name, "Header name must not be null");
        if (name.isBlank()) throw new IllegalArgumentException("Header name must not be blank");
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= 0x20 || c >= 0x7f || c == ':') {
                throw new IllegalArgumentException("Invalid character in header name '" + name + "'");
            }
        }
    }

    private static void checkHeaderValue(String name, String value) {
        Objects.requireNonNull(value, "Header value for " + name + " must not be null");
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\r' || c == '\n' || c == '\0' || (c < 0x20 && c != '\t') || c == 0x7f) {
                throw new IllegalArgumentException("Header value for " + name + " contains a forbidden control character");
            }
        }
    }
}
