package dev.bladejava;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** A request as it came, for webhooks, custom {@link Login} providers, and actions that read request metadata. */
public final class Request {
    private final String body;
    private final UnaryOperator<String> headers;
    private final UnaryOperator<String> queries;
    private final Map<String, String> headerMap;
    private final Map<String, String> queryMap;
    private final String ip;

    Request(String body, UnaryOperator<String> headers) {
        this(body, headers, _ -> null, "127.0.0.1");
    }

    Request(String body, UnaryOperator<String> headers, UnaryOperator<String> queries, String ip) {
        this.body = body;
        this.headers = headers;
        this.queries = queries;
        this.headerMap = Map.of();
        this.queryMap = Map.of();
        this.ip = ip == null ? "" : ip;
    }

    Request(String body, Map<String, String> headers, Map<String, String> queries, String ip) {
        var headerCopy = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        headerCopy.putAll(headers);
        var queryCopy = new TreeMap<String, String>();
        queryCopy.putAll(queries);
        this.body = body;
        this.headers = headerCopy::get;
        this.queries = queryCopy::get;
        this.headerMap = headerCopy;
        this.queryMap = queryCopy;
        this.ip = ip == null ? "" : ip;
    }

    /** For tests: a request with this body and these headers as name, value, name, value. */
    public static Request of(String body, String... headers) {
        if (headers.length % 2 != 0) throw new IllegalArgumentException("Give headers as name, value, name, value");
        var map = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < headers.length; i += 2) map.put(headers[i], headers[i + 1]);
        return new Request(body, map, Map.of(), "127.0.0.1");
    }

    Map<String, String> headerMap() {
        return headerMap;
    }

    Map<String, String> queryMap() {
        return queryMap;
    }

    public String body() {
        return body;
    }

    /** A Problem when the caller did not send it. */
    public String header(String name) {
        var value = headers.apply(name);
        if (value == null) throw new Problem("The header " + name + " is missing");
        return value;
    }

    /** A query parameter from the request URL. A Problem when missing. */
    public String query(String name) {
        var value = queries.apply(name);
        if (value == null) throw new Problem("The query parameter " + name + " is missing");
        return value;
    }

    /** The client IP address of this request. */
    public String ip() {
        return ip;
    }

    /** HMAC-SHA256 in hex, which is how most services sign. The key is a {@link Secret}, as a setting gives it. */
    public String hmac(Secret secret, String text) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.value().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new AssertionError("Every Java has HmacSHA256", e);
        }
    }
}
