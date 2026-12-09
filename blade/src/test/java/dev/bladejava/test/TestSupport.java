package dev.bladejava.test;

import dev.bladejava.internal.boot.Server;
import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TestSupport {

    private TestSupport() {}

    static final class RawResponse {
        final int status;
        final String statusLine;
        final Map<String, List<String>> headers;
        final byte[] bodyBytes;

        RawResponse(int status, String statusLine, Map<String, List<String>> headers, byte[] bodyBytes) {
            this.status = status;
            this.statusLine = statusLine;
            this.headers = headers;
            this.bodyBytes = bodyBytes;
        }

        String body() {
            return new String(bodyBytes, StandardCharsets.UTF_8);
        }

        String header(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return (values == null || values.isEmpty()) ? null : values.get(0);
        }

        List<String> headers(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            return values == null ? List.of() : Collections.unmodifiableList(values);
        }

        Object json() {
            return Json.parse(body());
        }

        Map<String, Object> jsonObject() {
            return Json.asObject(json());
        }

        List<Object> jsonArray() {
            return Json.asArray(json());
        }
    }

    static RawResponse get(int port, String path) throws IOException {
        return request(port, "GET", path, Map.of(), null);
    }

    static RawResponse postJson(int port, String path, String jsonBody) throws IOException {
        return request(port, "POST", path,
                Map.of("Content-Type", "application/json"),
                jsonBody.getBytes(StandardCharsets.UTF_8));
    }

    static RawResponse postJob(int port, String action, String jsonBody, String key) throws IOException {
        return request(port, "POST", "/api/" + action,
                Map.of("Content-Type", "application/json", "Idempotency-Key", key),
                jsonBody.getBytes(StandardCharsets.UTF_8));
    }

    static RawResponse request(int port, String method, String path,
                               Map<String, String> extraHeaders, byte[] body) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>();
        Server.admin(port).ifPresent(token -> headers.put("Authorization", "Bearer " + token));
        boolean hasHost = false;
        boolean hasConnection = false;
        boolean hasContentLength = false;
        boolean hasTransferEncoding = false;
        for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
            String lower = e.getKey().toLowerCase(Locale.ROOT);
            if ("host".equals(lower)) hasHost = true;
            if ("connection".equals(lower)) hasConnection = true;
            if ("content-length".equals(lower)) hasContentLength = true;
            if ("transfer-encoding".equals(lower)) hasTransferEncoding = true;
            headers.put(e.getKey(), e.getValue());
        }
        StringBuilder head = new StringBuilder();
        head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
        if (!hasHost) {
            head.append("Host: 127.0.0.1:").append(port).append("\r\n");
        }
        for (Map.Entry<String, String> e : headers.entrySet()) {
            head.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        if (body != null && !hasContentLength && !hasTransferEncoding) {
            head.append("Content-Length: ").append(body.length).append("\r\n");
        }
        if (!hasConnection) {
            head.append("Connection: close\r\n");
        }
        head.append("\r\n");

        ByteArrayOutputStream req = new ByteArrayOutputStream();
        req.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (body != null) {
            req.write(body);
        }
        return rawExchange(port, req.toByteArray());
    }

    static RawResponse postChunked(int port, String path, Map<String, String> extraHeaders,
                                   byte[] body, int chunkSize) throws IOException {
        Map<String, String> headers = new LinkedHashMap<>(extraHeaders);
        headers.put("Transfer-Encoding", "chunked");
        ByteArrayOutputStream chunked = new ByteArrayOutputStream();
        int offset = 0;
        while (offset < body.length) {
            int len = Math.min(chunkSize, body.length - offset);
            chunked.write((Integer.toHexString(len) + "\r\n").getBytes(StandardCharsets.ISO_8859_1));
            chunked.write(body, offset, len);
            chunked.write("\r\n".getBytes(StandardCharsets.ISO_8859_1));
            offset += len;
        }
        chunked.write("0\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
        return request(port, "POST", path, headers, chunked.toByteArray());
    }

    static RawResponse rawExchange(int port, String rawHttp) throws IOException {
        return rawExchange(port, rawHttp.getBytes(StandardCharsets.UTF_8));
    }

    static RawResponse rawExchange(int port, byte[] rawBytes) throws IOException {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            try {
                // Write in chunks so a server that responds early (e.g. 413) can still be read.
                int pos = 0;
                int step = 16_384;
                while (pos < rawBytes.length) {
                    int n = Math.min(step, rawBytes.length - pos);
                    out.write(rawBytes, pos, n);
                    pos += n;
                }
                out.flush();
            } catch (IOException ignored) {
                // Server may have sent an error response (such as 413) and closed the connection.
            }
            return readHttpResponse(new BufferedInputStream(socket.getInputStream()));
        }
    }

    static RawResponse readHttpResponse(BufferedInputStream in) throws IOException {
        String statusLine = readAsciiLine(in);
        if (statusLine == null) {
            throw new EOFException("Empty HTTP response");
        }
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2) {
            throw new IOException("Malformed HTTP status line: " + statusLine);
        }
        int status = Integer.parseInt(parts[1]);

        Map<String, List<String>> headers = new LinkedHashMap<>();
        String line;
        while ((line = readAsciiLine(in)) != null && !line.isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0) {
                String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                headers.computeIfAbsent(name, k -> new ArrayList<>()).add(value);
            }
        }

        byte[] body;
        if (status == 204 || status == 304) {
            body = new byte[0];
        } else {
            List<String> te = headers.get("transfer-encoding");
            boolean chunked = te != null && te.stream()
                    .anyMatch(v -> v.toLowerCase(Locale.ROOT).contains("chunked"));
            List<String> cl = headers.get("content-length");
            if (chunked) {
                body = readChunkedBody(in);
            } else if (cl != null && !cl.isEmpty()) {
                int len = Integer.parseInt(cl.get(0).trim());
                body = in.readNBytes(len);
            } else {
                body = in.readAllBytes();
            }
        }
        return new RawResponse(status, statusLine, headers, body);
    }

    private static byte[] readChunkedBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (true) {
            String sizeLine = readAsciiLine(in);
            if (sizeLine == null) break;
            int semi = sizeLine.indexOf(';');
            String hex = (semi >= 0 ? sizeLine.substring(0, semi) : sizeLine).trim();
            int size = Integer.parseInt(hex, 16);
            if (size == 0) {
                // Consume trailing headers until empty line
                while (true) {
                    String trailer = readAsciiLine(in);
                    if (trailer == null || trailer.isEmpty()) break;
                }
                break;
            }
            byte[] chunk = in.readNBytes(size);
            if (chunk.length != size) {
                throw new EOFException("Truncated chunk");
            }
            out.write(chunk);
            readAsciiLine(in); // trailing CRLF
        }
        return out.toByteArray();
    }

    private static String readAsciiLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        boolean seenAny = false;
        while ((b = in.read()) != -1) {
            seenAny = true;
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (!seenAny) return null;
        return buf.toString(StandardCharsets.ISO_8859_1);
    }

    static void assertFramingHeaders(RawResponse res) {
        String xfo = res.header("x-frame-options");
        assertNotNull(xfo, "Missing X-Frame-Options header on status " + res.status);
        assertEquals("DENY", xfo.trim().toUpperCase(Locale.ROOT),
                "X-Frame-Options must be DENY on status " + res.status);

        String csp = res.header("content-security-policy");
        assertNotNull(csp, "Missing Content-Security-Policy header on status " + res.status);
        assertTrue(csp.contains("frame-ancestors 'none'"),
                "Content-Security-Policy must contain frame-ancestors 'none' on status " + res.status
                        + ", got: " + csp);
    }

    static void assertErrorJson(RawResponse res, int expectedStatus, String... expectedSubstrings) {
        assertEquals(expectedStatus, res.status,
                "Expected status " + expectedStatus + " but got " + res.status + " body=" + res.body());
        Map<String, Object> obj = res.jsonObject();
        assertTrue(obj.containsKey("error"), "Expected 'error' field in " + res.body());
        String msg = Json.asString(obj.get("error"));
        assertNotNull(msg, "Error message should be non-null in " + res.body());
        assertTrue(!msg.isBlank(), "Error message should be non-blank in " + res.body());
        assertTrue(Json.asString(obj.get("code")) instanceof String code && code.matches("[a-z][a-z0-9_]*"), "Expected a 'code' in " + res.body());
        String lower = msg.toLowerCase(Locale.ROOT);
        for (String sub : expectedSubstrings) {
            assertTrue(lower.contains(sub.toLowerCase(Locale.ROOT)),
                    "Expected error message to mention '" + sub + "', got: " + msg);
        }
    }

    // ---- Child JVM runner ----

    static final class ChildJvm implements AutoCloseable {
        private final Process process;
        private final StringBuffer stdout = new StringBuffer();
        private final StringBuffer stderr = new StringBuffer();
        private final CompletableFuture<Integer> readyPort = new CompletableFuture<>();
        private final Thread outThread;
        private final Thread errThread;

        private ChildJvm(Process process) {
            this.process = process;
            this.outThread = new Thread(() -> readStream(process.getInputStream(), stdout, true), "child-stdout");
            this.errThread = new Thread(() -> readStream(process.getErrorStream(), stderr, false), "child-stderr");
            this.outThread.setDaemon(true);
            this.errThread.setDaemon(true);
            this.outThread.start();
            this.errThread.start();
        }

        static ChildJvm start(Class<?> mainClass, Map<String, String> envOverrides,
                              Path workDir, String... args) throws IOException {
            String javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            List<String> cmd = new ArrayList<>();
            cmd.add(javaBin);
            cmd.add("-cp");
            cmd.add(System.getProperty("java.class.path"));
            cmd.add(mainClass.getName());
            Collections.addAll(cmd, args);

            ProcessBuilder pb = new ProcessBuilder(cmd);
            if (workDir != null) {
                pb.directory(workDir.toFile());
            }
            Map<String, String> env = pb.environment();
            for (Map.Entry<String, String> e : envOverrides.entrySet()) {
                if (e.getValue() == null) {
                    env.remove(e.getKey());
                } else {
                    env.put(e.getKey(), e.getValue());
                }
            }
            return new ChildJvm(pb.start());
        }

        private void readStream(InputStream in, StringBuffer sink, boolean watchReady) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    sink.append(line).append('\n');
                    if (watchReady && line.startsWith("READY:")) {
                        readyPort.complete(Integer.parseInt(line.substring("READY:".length()).trim()));
                    }
                }
            } catch (IOException ignored) {
            } finally {
                if (watchReady && !readyPort.isDone()) {
                    readyPort.completeExceptionally(new IOException("Child exited before READY"));
                }
            }
        }

        int awaitReady(Duration timeout) throws Exception {
            try {
                return readyPort.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (Exception e) {
                waitForExit(Duration.ofSeconds(2));
                throw new AssertionError("Child did not become ready. stdout=\n" + stdout()
                        + "\nstderr=\n" + stderr(), e);
            }
        }

        /** Like kill -9. */
        void kill() throws InterruptedException {
            process.destroyForcibly().waitFor();
        }

        int stopAndWait(Duration timeout) throws Exception {
            try {
                OutputStream in = process.getOutputStream();
                in.write("STOP\n".getBytes(StandardCharsets.UTF_8));
                in.flush();
                in.close();
            } catch (IOException ignored) {
            }
            return waitForExit(timeout);
        }

        int waitForExit(Duration timeout) throws InterruptedException {
            boolean exited = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!exited) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
            outThread.join(2_000);
            errThread.join(2_000);
            return process.exitValue();
        }

        String stdout() {
            return stdout.toString();
        }

        String stderr() {
            return stderr.toString();
        }

        String combinedLogs() {
            return stdout() + "\n" + stderr();
        }

        @Override
        public void close() {
            if (process.isAlive()) {
                try {
                    process.getOutputStream().close();
                } catch (IOException ignored) {
                }
                try {
                    if (!process.waitFor(3, TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(3, TimeUnit.SECONDS);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    process.destroyForcibly();
                }
            }
            try {
                outThread.join(1_000);
                errThread.join(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // ---- Minimal strict JSON parser for test assertions ----

    static final class Json {
        private final String s;
        private int pos;

        private Json(String s) {
            this.s = s;
        }

        static Object parse(String text) {
            assertNotNull(text, "JSON input must not be null");
            Json p = new Json(text);
            Object val = p.readValue();
            p.skipWs();
            if (p.pos != p.s.length()) {
                throw new AssertionError("Trailing content in JSON at " + p.pos + ": " + text);
            }
            return val;
        }

        @SuppressWarnings("unchecked")
        static Map<String, Object> asObject(Object v) {
            assertInstanceOf(Map.class, v, "Expected JSON object, got: " + v);
            return (Map<String, Object>) v;
        }

        @SuppressWarnings("unchecked")
        static List<Object> asArray(Object v) {
            assertInstanceOf(List.class, v, "Expected JSON array, got: " + v);
            return (List<Object>) v;
        }

        static String asString(Object v) {
            assertInstanceOf(String.class, v, "Expected JSON string, got: " + v);
            return (String) v;
        }

        static BigDecimal asDecimal(Object v) {
            assertInstanceOf(BigDecimal.class, v, "Expected JSON number, got: " + v);
            return (BigDecimal) v;
        }

        static int asInt(Object v) {
            return asDecimal(v).intValueExact();
        }

        static long asLong(Object v) {
            return asDecimal(v).longValueExact();
        }

        static boolean asBool(Object v) {
            assertInstanceOf(Boolean.class, v, "Expected JSON boolean, got: " + v);
            return (Boolean) v;
        }

        static String quote(String s) {
            StringBuilder sb = new StringBuilder("\"");
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                switch (c) {
                    case '"' -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\b' -> sb.append("\\b");
                    case '\f' -> sb.append("\\f");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default -> {
                        if (c < 0x20) {
                            sb.append(String.format("\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
            return sb.append('"').toString();
        }

        private void skipWs() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }

        private Object readValue() {
            skipWs();
            if (pos >= s.length()) throw new AssertionError("Unexpected end of JSON: " + s);
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield readNumber();
                    throw new AssertionError("Unexpected char '" + c + "' at " + pos + " in: " + s);
                }
            };
        }

        private Map<String, Object> readObject() {
            pos++; // '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == '}') {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                if (pos >= s.length() || s.charAt(pos) != '"') {
                    throw new AssertionError("Expected string key at " + pos + " in: " + s);
                }
                String key = readString();
                skipWs();
                expect(':');
                Object val = readValue();
                map.put(key, val);
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    expect('}');
                    return map;
                }
            }
        }

        private List<Object> readArray() {
            pos++; // '['
            List<Object> list = new ArrayList<>();
            skipWs();
            if (pos < s.length() && s.charAt(pos) == ']') {
                pos++;
                return list;
            }
            while (true) {
                list.add(readValue());
                skipWs();
                if (pos < s.length() && s.charAt(pos) == ',') {
                    pos++;
                } else {
                    expect(']');
                    return list;
                }
            }
        }

        private String readString() {
            pos++; // '"'
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) throw new AssertionError("Unterminated escape in: " + s);
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"', '\\', '/' -> sb.append(e);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            String hex = s.substring(pos, pos + 4);
                            pos += 4;
                            sb.append((char) Integer.parseInt(hex, 16));
                        }
                        default -> throw new AssertionError("Invalid escape \\" + e + " in: " + s);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new AssertionError("Unterminated string in: " + s);
        }

        private BigDecimal readNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            if (pos < s.length() && s.charAt(pos) == '.') {
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            return new BigDecimal(s.substring(start, pos));
        }

        private Object readLiteral(String expected, Object value) {
            if (!s.startsWith(expected, pos)) {
                throw new AssertionError("Expected " + expected + " at " + pos + " in: " + s);
            }
            pos += expected.length();
            return value;
        }

        private void expect(char c) {
            if (pos >= s.length() || s.charAt(pos) != c) {
                throw new AssertionError("Expected '" + c + "' at " + pos + " in: " + s);
            }
            pos++;
        }
    }
}
