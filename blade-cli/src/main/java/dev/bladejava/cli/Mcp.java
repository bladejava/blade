package dev.bladejava.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Bridges stdio JSON-RPC (used by .mcp.json, Codex, and Gemini) to the locally running Blade program's /mcp endpoint.
 */
final class Mcp {
    static final String SECRET_HEADER = "X-Blade-Mcp-Secret";
    private static final InetAddress LOCAL = InetAddress.ofLiteral("127.0.0.1");

    private Mcp() {}

    static int run(String[] args) throws IOException, InterruptedException {
        if (args.length != 0) throw new Main.Failure("Usage: blade mcp");
        var data = Path.of(System.getenv().getOrDefault("BLADE_DATA", "data"));
        int port = findPort(data);
        var secret = readSecret(data);
        var endpoint = URI.create("http://127.0.0.1:" + port + "/mcp");

        try (var client = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
                var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                var trimmed = line.strip();
                if (trimmed.isEmpty()) continue;
                forward(client, endpoint, secret, trimmed);
            }
        }
        return 0;
    }

    static int findPort(Path data) throws IOException {
        var primary = data.resolve("port");
        if (Files.isRegularFile(primary)) {
            return parsePort(primary);
        }
        var candidates = new ArrayList<Path>();
        collectPortFiles(data, candidates);
        collectPortFiles(data.resolve("ports"), candidates);
        candidates.sort(Comparator.comparing(Path::toString));

        Integer firstValid = null;
        for (var file : candidates) {
            int port = parsePort(file);
            if (firstValid == null) firstValid = port;
            if (isListening(port)) return port;
        }
        if (firstValid != null) return firstValid;

        throw new Main.Failure("No running Blade program found (missing " + primary + "). Start it with ./blade run first.");
    }

    private static void collectPortFiles(Path dir, List<Path> out) throws IOException {
        if (!Files.isDirectory(dir)) return;
        try (var files = Files.list(dir)) {
            for (var file : files.toList()) {
                if (!Files.isRegularFile(file)) continue;
                var name = file.getFileName().toString();
                if (name.equals("port") || name.endsWith(".port") || name.startsWith("port-")) {
                    out.add(file);
                }
            }
        }
    }

    private static int parsePort(Path file) throws IOException {
        var raw = Files.readString(file, StandardCharsets.UTF_8).strip();
        try {
            int port = Integer.parseInt(raw);
            if (port >= 1 && port <= 65535) return port;
        } catch (NumberFormatException ignored) {
            // Reported below.
        }
        throw new Main.Failure("Invalid port in " + file + ": '" + raw + "'");
    }

    private static boolean isListening(int port) {
        try (var socket = new Socket()) {
            socket.connect(new InetSocketAddress(LOCAL, port), 150);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    static Optional<String> readSecret(Path data) throws IOException {
        var file = data.resolve("mcp-secret");
        if (!Files.isRegularFile(file)) return Optional.empty();
        var secret = Files.readString(file, StandardCharsets.UTF_8).strip();
        return secret.isEmpty() ? Optional.empty() : Optional.of(secret);
    }

    private static void forward(HttpClient client, URI endpoint, Optional<String> secret, String jsonLine)
            throws InterruptedException {
        var id = extractId(jsonLine);
        var reqBuilder = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMinutes(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(BodyPublishers.ofString(jsonLine, StandardCharsets.UTF_8));
        secret.ifPresent(s -> reqBuilder.header(SECRET_HEADER, s));

        try {
            var res = client.send(reqBuilder.build(), BodyHandlers.ofString(StandardCharsets.UTF_8));
            int status = res.statusCode();
            var body = res.body();
            if (status == 202 || status == 204 || body == null || body.isBlank()) return;

            var contentType = res.headers().firstValue("Content-Type").orElse("");
            if (contentType.toLowerCase(java.util.Locale.ROOT).startsWith("text/event-stream")) {
                emitSse(body);
                return;
            }
            var singleLine = oneLine(body);
            if (status >= 400 && !singleLine.contains("\"jsonrpc\"")) {
                var msg = "MCP endpoint returned HTTP " + status + ": " + singleLine;
                System.err.println(msg);
                id.ifPresent(reqId -> emitError(reqId, msg));
                return;
            }
            System.out.println(singleLine);
            System.out.flush();
        } catch (IOException e) {
            var msg = "Cannot reach Blade MCP endpoint at " + endpoint + ": " + e.getMessage();
            System.err.println(msg);
            id.ifPresent(reqId -> emitError(reqId, msg));
        }
    }

    private static void emitSse(String body) {
        var data = new StringBuilder();
        for (var line : body.split("\\R", -1)) {
            if (line.startsWith("data:")) {
                if (!data.isEmpty()) data.append(' ');
                data.append(line.substring("data:".length()).strip());
            } else if (line.isBlank() && !data.isEmpty()) {
                System.out.println(oneLine(data.toString()));
                System.out.flush();
                data.setLength(0);
            }
        }
        if (!data.isEmpty()) {
            System.out.println(oneLine(data.toString()));
            System.out.flush();
        }
    }

    private static void emitError(String idJson, String message) {
        System.out.println("{\"jsonrpc\":\"2.0\",\"id\":" + idJson + ",\"error\":{\"code\":-32000,\"message\":"
                + jsonString(message) + "}}");
        System.out.flush();
    }

    private static String oneLine(String text) {
        return text.replace("\r", "").replace("\n", "").strip();
    }

    private static String jsonString(String s) {
        var out = new StringBuilder(s.length() + 4);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
        return out.toString();
    }

    /** Extracts the top-level JSON-RPC {@code id} token when present and non-null. */
    static Optional<String> extractId(String json) {
        int n = json.length();
        int i = skipWs(json, 0);
        if (i >= n || json.charAt(i) != '{') return Optional.empty();
        i = skipWs(json, i + 1);
        while (i < n && json.charAt(i) != '}') {
            if (json.charAt(i) != '"') return Optional.empty();
            int keyEnd = scanStringEnd(json, i);
            if (keyEnd < 0) return Optional.empty();
            var key = json.substring(i + 1, keyEnd - 1);
            i = skipWs(json, keyEnd);
            if (i >= n || json.charAt(i) != ':') return Optional.empty();
            i = skipWs(json, i + 1);
            int valEnd = scanValueEnd(json, i);
            if (valEnd < 0) return Optional.empty();
            if (key.equals("id")) {
                var token = json.substring(i, valEnd).strip();
                return token.equals("null") ? Optional.empty() : Optional.of(token);
            }
            i = skipWs(json, valEnd);
            if (i < n && json.charAt(i) == ',') i = skipWs(json, i + 1);
        }
        return Optional.empty();
    }

    private static int skipWs(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    private static int scanStringEnd(String s, int start) {
        int i = start + 1;
        while (i < s.length()) {
            char c = s.charAt(i++);
            if (c == '\\') {
                if (i < s.length()) i++;
            } else if (c == '"') {
                return i;
            }
        }
        return -1;
    }

    private static int scanValueEnd(String s, int i) {
        if (i >= s.length()) return -1;
        char c = s.charAt(i);
        if (c == '"') return scanStringEnd(s, i);
        if (c == '{' || c == '[') {
            int depth = 0;
            while (i < s.length()) {
                char ch = s.charAt(i);
                if (ch == '"') {
                    i = scanStringEnd(s, i);
                    if (i < 0) return -1;
                    continue;
                }
                if (ch == '{' || ch == '[') depth++;
                else if (ch == '}' || ch == ']') {
                    depth--;
                    if (depth == 0) return i + 1;
                }
                i++;
            }
            return -1;
        }
        int start = i;
        while (i < s.length()) {
            char ch = s.charAt(i);
            if (ch == ',' || ch == '}' || ch == ']' || Character.isWhitespace(ch)) break;
            i++;
        }
        return i > start ? i : -1;
    }
}
