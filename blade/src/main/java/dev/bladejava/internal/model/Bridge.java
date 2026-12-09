package dev.bladejava.internal.model;

import dev.bladejava.Job;
import dev.bladejava.Json;
import dev.bladejava.Model;
import dev.bladejava.Paging;
import dev.bladejava.Request;
import dev.bladejava.Response;
import dev.bladejava.Upload;
import dev.bladejava.User;
import dev.bladejava.internal.spi.Access;
import dev.bladejava.internal.spi.JobRecorder;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Typed convenience wrapper around {@link Access} for engine internals. */
public final class Bridge {
    private Bridge() {}

    public static Job newJob(JobRecorder recorder) {
        return (Job) Access.get().newJob(recorder);
    }

    public static Json newJson(Object tree) {
        return (Json) Access.get().newJson(tree);
    }

    public static Object jsonTree(Json json) {
        return Access.get().jsonTree(json);
    }

    public static User newUser(long id, String name, String email, boolean admin, boolean guest) {
        return (User) Access.get().newUser(id, name, email, admin, guest, Set.of());
    }

    public static User newUser(long id, String name, String email, boolean admin, boolean guest, Set<String> roles) {
        return (User) Access.get().newUser(id, name, email, admin, guest, roles);
    }

    public static boolean isGuest(User user) {
        return Access.get().isGuest(user);
    }

    public static Set<String> userRoles(User user) {
        return Access.get().userRoles(user);
    }

    private static final Set<String> SENSITIVE_HEADERS = Set.of("authorization", "cookie", "proxy-authorization", "x-blade-mcp-secret");

    public static Request newRequest(String body, UnaryOperator<String> headers) {
        return (Request) Access.get().newRequest(body, headers, _ -> null, "127.0.0.1");
    }

    public static Request newRequest(String body, UnaryOperator<String> headers, UnaryOperator<String> query, String ip) {
        return (Request) Access.get().newRequest(body, headers, query, ip);
    }

    public static Request newRequest(String body, Map<String, List<String>> headers, Map<String, List<String>> queries, String ip) {
        var headerMap = new LinkedHashMap<String, String>();
        if (headers != null) {
            headers.forEach((k, v) -> {
                if (k != null && v != null && !v.isEmpty()) headerMap.put(k, v.getFirst());
            });
        }
        var queryMap = new LinkedHashMap<String, String>();
        if (queries != null) {
            queries.forEach((k, v) -> {
                if (k != null && v != null && !v.isEmpty()) queryMap.put(k, v.getFirst());
            });
        }
        return (Request) Access.get().newRequest(body, headerMap, queryMap, ip);
    }

    public static String serializeRequest(Request request) {
        var safeHeaders = new LinkedHashMap<String, String>();
        Access.get().requestHeaders(request).forEach((k, v) -> {
            if (!SENSITIVE_HEADERS.contains(k.toLowerCase(Locale.ROOT))) safeHeaders.put(k, v);
        });
        var queries = new LinkedHashMap<>(Access.get().requestQueries(request));
        return JsonCodec.print(JsonCodec.object("ip", request.ip(), "headers", safeHeaders, "queries", queries));
    }

    public static Request deserializeRequest(String json) {
        var map = JsonCodec.parseObject(json);
        var ip = map.get("ip") instanceof String s ? s : "";
        var headers = new LinkedHashMap<String, String>();
        if (map.get("headers") instanceof Map<?, ?> rawHeaders) {
            rawHeaders.forEach((k, v) -> {
                if (k instanceof String ks && v instanceof String vs) headers.put(ks, vs);
            });
        }
        var queries = new LinkedHashMap<String, String>();
        if (map.get("queries") instanceof Map<?, ?> rawQueries) {
            rawQueries.forEach((k, v) -> {
                if (k instanceof String ks && v instanceof String vs) queries.put(ks, vs);
            });
        }
        return (Request) Access.get().newRequest("", headers, queries, ip);
    }

    public static int responseStatus(Response r) {
        return Access.get().responseStatus(r);
    }

    public static String responseContentType(Response r) {
        return Access.get().responseContentType(r);
    }

    public static byte[] responseBody(Response r) {
        return Access.get().responseBody(r);
    }

    public static Map<String, String> responseHeaders(Response r) {
        return Access.get().responseHeaders(r);
    }

    public static Upload newUpload(UUID id, String name, String type, long size, boolean isPublic, byte[] bytes, Object database) {
        return (Upload) Access.get().newUpload(id, name, type, size, isPublic, bytes, database);
    }

    public static Upload newUpload(UUID id, String name, String type, long size, byte[] bytes, Object database) {
        return newUpload(id, name, type, size, false, bytes, database);
    }

    public static UUID uploadId(Upload upload) {
        return Access.get().uploadId(upload);
    }

    public static boolean uploadIsPublic(Upload upload) {
        return Access.get().uploadIsPublic(upload);
    }

    public static void uploadMarkStored(Upload upload, UUID storedId, Object database) {
        Access.get().uploadMarkStored(upload, storedId, database);
    }

    public static int pagingPage(Paging paging) {
        return Access.get().pagingPage(paging);
    }

    public static int pagingSize(Paging paging) {
        return Access.get().pagingSize(paging);
    }

    public static Optional<String> pagingAfter(Paging paging) {
        return Access.get().pagingAfter(paging);
    }

    public static Optional<Access.ModelTurn> nextModelTurn(Model model) {
        return Access.get().nextModelTurn(model);
    }

    public static int modelUsedTurns(Model model) {
        return Access.get().modelUsedTurns(model);
    }

    public static int modelTurnCount(Model model) {
        return Access.get().modelTurnCount(model);
    }
}
