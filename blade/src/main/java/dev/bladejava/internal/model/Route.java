package dev.bladejava.internal.model;

import dev.bladejava.Blade;
import dev.bladejava.Prefix;
import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.Write;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The HTTP method and path pattern of an action: {@code /api/{class}/{method}} unless the class has a {@link Prefix} or the method a {@code path}.
 */
public record Route(String method, String template, List<Segment> segments, List<String> paramNames, boolean custom)
        implements Comparable<Route> {

    public sealed interface Segment permits Literal, Param {}
    public record Literal(String text) implements Segment {}
    public record Param(String name) implements Segment {}

    private static final Set<String> WRITE_METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> RESERVED_EXACT = Set.of("/blade", "/mcp", "/health", "/api/blade", "/openapi.json");
    private static final Pattern IDENTIFIER = Pattern.compile("[a-zA-Z_][a-zA-Z0-9_]*");

    /** Only Blade's own actions are at /api/blade. */
    public static Route of(boolean write, String actionName, Optional<String> prefix, String rawPath, Types.Fields fields, boolean webhook, boolean own, String label) {
        prefix.ifPresent(start -> checkPath(start, label));
        if (rawPath.isEmpty()) {
            int dot = actionName.indexOf('.');
            var path = prefix.orElse("/api/" + actionName.substring(0, dot)) + "/" + actionName.substring(dot + 1);
            return parse(write ? "POST" : "GET", path, fields, false, own, label);
        }
        String method;
        String path;
        if (rawPath.startsWith("/")) {
            method = write ? "POST" : "GET";
            path = rawPath;
        } else {
            int space = rawPath.indexOf(' ');
            if (space <= 0 || space == rawPath.length() - 1) {
                throw new IllegalStateException(label + " has invalid path '" + rawPath
                        + "'. Start it with '/', or '<METHOD> /...' (for example, \"DELETE /v1/items/{id}\").");
            }
            method = rawPath.substring(0, space);
            path = rawPath.substring(space + 1);
            if (!write) {
                if (!method.equals("GET")) {
                    throw new IllegalStateException(label + " is a @Read, so its path cannot use " + method + ". Use GET or make it a @Write.");
                }
            } else {
                if (!WRITE_METHODS.contains(method)) {
                    throw new IllegalStateException(label + " has unsupported HTTP method '" + method + "' in path '" + rawPath
                            + "'. Use GET, POST, PUT, PATCH, or DELETE.");
                }
                if (webhook && !method.equals("POST")) {
                    throw new IllegalStateException(label + " takes a Request (a webhook), so its path must use POST.");
                }
            }
        }
        if (prefix.isPresent()) path = path.equals("/") ? prefix.get() : prefix.get() + path;
        return parse(method, path, fields, true, own, label);
    }

    private static Route parse(String method, String path, Types.Fields fields, boolean custom, boolean own, String label) {
        if (!own) checkPath(path, label);
        var segments = new ArrayList<Segment>();
        var params = new ArrayList<String>();
        if (!path.equals("/")) {
            for (var rawSegment : path.substring(1).split("/", -1)) {
                if (rawSegment.isEmpty() || rawSegment.equals(".") || rawSegment.equals("..")) {
                    throw new IllegalStateException(label + " has invalid segment '" + rawSegment + "' in path '" + path + "'.");
                }
                if (rawSegment.startsWith("{") && rawSegment.endsWith("}")) {
                    var paramName = rawSegment.substring(1, rawSegment.length() - 1);
                    if (!IDENTIFIER.matcher(paramName).matches()) {
                        throw new IllegalStateException(label + " has invalid path parameter '{" + paramName + "}' in path '" + path + "'.");
                    }
                    if (params.contains(paramName)) {
                        throw new IllegalStateException(label + " repeats path parameter '{" + paramName + "}' in path '" + path + "'.");
                    }
                    var field = fields.list().stream().filter(f -> f.name().equals(paramName)).findFirst()
                            .orElseThrow(() -> new IllegalStateException(label + " has '{" + paramName + "}' in path '" + path
                                    + "', but has no parameter named '" + paramName + "'."));
                    if (!(field.kind() instanceof Types.Scalar<?, ?>)) {
                        throw new IllegalStateException(label + " has path parameter '{" + paramName + "}' of non-scalar type. "
                                + "Path parameters must be a single required scalar value (such as String, int, long, UUID, or an enum).");
                    }
                    segments.add(new Param(paramName));
                    params.add(paramName);
                } else if (rawSegment.contains("{") || rawSegment.contains("}")) {
                    throw new IllegalStateException(label + " has malformed path parameter '" + rawSegment + "' in path '" + path
                            + "'. Put '{name}' as a whole path segment.");
                } else {
                    segments.add(new Literal(rawSegment));
                }
            }
        }
        return new Route(method, path, List.copyOf(segments), List.copyOf(params), custom);
    }

    private static void checkPath(String path, String label) {
        if (!path.startsWith("/")) {
            throw new IllegalStateException(label + " has invalid path '" + path + "'. Paths must start with '/'.");
        }
        for (int i = 0; i < path.length(); i++) {
            char c = path.charAt(i);
            if (c <= 0x20 || c == '?' || c == '#' || c == '\\') {
                throw new IllegalStateException(label + " has invalid character in path '" + path + "'.");
            }
        }
        if (path.length() > 1 && path.endsWith("/")) {
            throw new IllegalStateException(label + " has trailing '/' in path '" + path + "'. Remove the trailing slash.");
        }
        if (isReserved(path)) {
            throw new IllegalStateException(label + " uses reserved path '" + path
                    + "'. /blade, /mcp, /health, /api/blade, and /openapi.json belong to Blade.");
        }
    }

    public static boolean isReserved(String path) {
        return RESERVED_EXACT.contains(path)
                || path.startsWith("/blade/")
                || path.startsWith("/mcp/")
                || path.startsWith("/health/")
                || path.startsWith("/api/blade/");
    }

    /** Normalized signature for conflict detection: e.g. "GET /v1/items/{}". */
    public String skeleton() {
        return method + " " + pathSkeleton();
    }

    public String pathSkeleton() {
        if (segments.isEmpty()) return "/";
        return "/" + segments.stream().map(seg -> switch (seg) {
            case Literal lit -> lit.text();
            case Param _ -> "{}";
        }).collect(Collectors.joining("/"));
    }

    /** Matches raw path segments (pre-split, URL-decoded per segment) and returns extracted parameter values. */
    public Optional<Map<String, String>> match(List<String> rawSegments) {
        if (rawSegments.size() != segments.size()) return Optional.empty();
        var extracted = new LinkedHashMap<String, String>();
        for (int i = 0; i < segments.size(); i++) {
            var raw = rawSegments.get(i);
            var decoded = URLDecoder.decode(raw, StandardCharsets.UTF_8);
            switch (segments.get(i)) {
                case Literal lit -> {
                    if (!decoded.equals(lit.text())) return Optional.empty();
                }
                case Param p -> extracted.put(p.name(), decoded);
            }
        }
        return Optional.of(extracted);
    }

    /** Literal segments sort before parameter segments so specific routes always beat parameterized routes. */
    @Override
    public int compareTo(Route other) {
        int len = Math.min(segments.size(), other.segments.size());
        for (int i = 0; i < len; i++) {
            boolean aParam = segments.get(i) instanceof Param;
            boolean bParam = other.segments.get(i) instanceof Param;
            if (aParam != bParam) return aParam ? 1 : -1;
        }
        return Comparator.comparingInt((Route r) -> r.segments.size()).thenComparing(Route::template).compare(this, other);
    }
}
