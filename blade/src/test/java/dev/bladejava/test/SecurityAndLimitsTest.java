package dev.bladejava.test;

import dev.bladejava.Blade;
import dev.bladejava.Db;
import dev.bladejava.Problem;
import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import dev.bladejava.Write;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SecurityAndLimitsTest {

    public record Pair(String a, String b) {}

    public record Node(Optional<Node> next) {}

    public static class SecApp {
        @Read(value = EVERYONE, about = "Simple ping")
        public String ping() {
            return "pong";
        }

        @Write(value = EVERYONE, about = "Echo text")
        public String echo(String text) {
            return text;
        }

        @Write(value = EVERYONE, about = "Echo pair")
        public Pair echoPair(Pair pair) {
            return pair;
        }

        @Write(value = EVERYONE, about = "Echo decimal")
        public BigDecimal echoDecimal(BigDecimal amount) {
            return amount;
        }

        @Read(value = EVERYONE, about = "Throw Problem")
        public String problem() {
            throw new Problem("expected problem");
        }

        @Read(value = EVERYONE, about = "Throw RuntimeException")
        public String crash() {
            throw new RuntimeException("SECRET_CRASH_DETAIL");
        }

        @Read(value = EVERYONE, about = "Return NaN")
        public double returnNan() {
            return Double.NaN;
        }

        @Read(value = EVERYONE, about = "Return a number with too large an exponent")
        public BigDecimal returnHugeExponent() {
            return new BigDecimal("1e1001");
        }

        @Read(value = EVERYONE, about = "Return a number with too many digits")
        public BigDecimal returnTooManyDigits() {
            return new BigDecimal("9".repeat(1101));
        }

        @Read(value = EVERYONE, about = "Return positive infinity")
        public double returnPosInf() {
            return Double.POSITIVE_INFINITY;
        }

        @Read(value = EVERYONE, about = "Return negative infinity")
        public double returnNegInf() {
            return Double.NEGATIVE_INFINITY;
        }
    }

    public static class DepthApp {
        @Write(value = EVERYONE, about = "Accept recursive node")
        public int acceptNode(Node node) {
            int depth = 0;
            Node cur = node;
            while (cur != null) {
                depth++;
                cur = cur.next().orElse(null);
            }
            return depth;
        }

        @Read(value = EVERYONE, about = "Return recursive node of given depth")
        public Node buildNode(int depth) {
            Node cur = new Node(Optional.empty());
            for (int i = 1; i < depth; i++) {
                cur = new Node(Optional.of(cur));
            }
            return cur;
        }
    }

    @Test
    void listensOnlyOnLoopback127001() throws Exception {
        InetAddress nonLoopback = findNonLoopbackIpv4();
        Assumptions.assumeTrue(nonLoopback != null, "No non-loopback IPv4 interface available");

        try (var app = Server.start(new SecApp())) {
            // 127.0.0.1 accepts connections
            assertEquals(200, TestSupport.get(app.port(), "/api/secApp/ping").status);

            // Non-loopback IPv4 interface must refuse connections
            assertThrows(IOException.class, () -> {
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(nonLoopback, app.port()), 1500);
                }
            }, "Server must not bind to non-loopback address " + nonLoopback.getHostAddress());
        }
    }

    @Test
    void hostHeaderAllowsOnly127001AndLocalhostWithBoundPort() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();
            int wrongPort = port == 65535 ? port - 1 : port + 1;

            // Allowed Hosts
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "127.0.0.1:" + port), null).status);
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "localhost:" + port), null).status);

            // Two Host headers, even if the first is right. Newer servers already refuse them as bad HTTP.
            assertTrue(Set.of(400, 403).contains(TestSupport.rawExchange(port, "GET /api/secApp/ping HTTP/1.1\r\nHost: 127.0.0.1:" + port
                    + "\r\nHost: evil.com\r\nConnection: close\r\n\r\n").status));

            // Rejected Hosts must return 403 across /, /api/*, and /mcp
            List<String> badHosts = List.of(
                    "evil.com",
                    "evil.com:" + port,
                    "127.0.0.1",
                    "localhost",
                    "127.0.0.1:" + wrongPort,
                    "localhost:" + wrongPort,
                    "localhost.evil.com:" + port,
                    "127.0.0.1.evil.com:" + port,
                    "[::1]:" + port
            );

            for (String badHost : badHosts) {
                var rRoot = TestSupport.request(port, "GET", "/", Map.of("Host", badHost), null);
                assertEquals(403, rRoot.status, "GET / with Host=" + badHost + " must be 403");
                TestSupport.assertFramingHeaders(rRoot);

                var rRead = TestSupport.request(port, "GET", "/api/secApp/ping", Map.of("Host", badHost), null);
                assertEquals(403, rRead.status, "GET /api/secApp/ping with Host=" + badHost + " must be 403");

                var rWrite = TestSupport.request(port, "POST", "/api/secApp/echo",
                        Map.of("Host", badHost, "Content-Type", "application/json"),
                        "{\"text\":\"hi\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(403, rWrite.status, "POST /api/secApp/echo with Host=" + badHost + " must be 403");

                var rMcp = TestSupport.request(port, "POST", "/mcp",
                        mcpDiscoverHeaders(badHost), mcpDiscoverBody());
                assertEquals(403, rMcp.status, "POST /mcp with Host=" + badHost + " must be 403");
            }
        }
    }

    @Test
    void originHeaderRequiresExactHttpLocalOrigin() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();
            int wrongPort = port == 65535 ? port - 1 : port + 1;

            // Matching http Origins succeed
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "127.0.0.1:" + port, "Origin", "http://127.0.0.1:" + port), null).status);
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "localhost:" + port, "Origin", "http://localhost:" + port), null).status);

            assertEquals(403, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "localhost:" + port, "Origin", "http://127.0.0.1:" + port), null).status);

            List<String> badOrigins = List.of(
                    "http://localhost:" + port, // allowed only with Host localhost
                    "https://127.0.0.1:" + port,
                    "https://localhost:" + port,
                    "http://evil.com",
                    "http://evil.com:" + port,
                    "http://127.0.0.1:" + wrongPort,
                    "http://localhost:" + wrongPort,
                    "http://127.0.0.1",
                    "http://localhost",
                    "null",
                    "http://127.0.0.1:" + port + "/extra"
            );

            for (String badOrigin : badOrigins) {
                var rRead = TestSupport.request(port, "GET", "/api/secApp/ping",
                        Map.of("Origin", badOrigin), null);
                assertEquals(403, rRead.status, "GET /api/secApp/ping with Origin=" + badOrigin + " must be 403");
                TestSupport.assertFramingHeaders(rRead);

                var rWrite = TestSupport.request(port, "POST", "/api/secApp/echo",
                        Map.of("Content-Type", "application/json", "Origin", badOrigin),
                        "{\"text\":\"hi\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(403, rWrite.status, "POST /api/secApp/echo with Origin=" + badOrigin + " must be 403");

                Map<String, String> mcpHeaders = mcpDiscoverHeaders("127.0.0.1:" + port);
                mcpHeaders.put("Origin", badOrigin);
                var rMcp = TestSupport.request(port, "POST", "/mcp", mcpHeaders, mcpDiscoverBody());
                assertEquals(403, rMcp.status, "POST /mcp with Origin=" + badOrigin + " must be 403");
            }
        }
    }

    @Test
    void secFetchSiteWithoutOriginAllowsOnlySameOriginOrNone() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();

            // Allowed when Origin is absent
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Sec-Fetch-Site", "same-origin"), null).status);
            assertEquals(200, TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Sec-Fetch-Site", "none"), null).status);
            assertEquals(200, TestSupport.get(port, "/api/secApp/ping").status);

            // Refused with 403 when Origin is absent
            for (String bad : List.of("cross-site", "same-site", "bogus")) {
                var rRead = TestSupport.request(port, "GET", "/api/secApp/ping",
                        Map.of("Sec-Fetch-Site", bad), null);
                assertEquals(403, rRead.status, "GET /api/secApp/ping with Sec-Fetch-Site=" + bad + " must be 403");

                var rWrite = TestSupport.request(port, "POST", "/api/secApp/echo",
                        Map.of("Content-Type", "application/json", "Sec-Fetch-Site", bad),
                        "{\"text\":\"hi\"}".getBytes(StandardCharsets.UTF_8));
                assertEquals(403, rWrite.status, "POST /api/secApp/echo with Sec-Fetch-Site=" + bad + " must be 403");

                Map<String, String> mcpHeaders = mcpDiscoverHeaders("127.0.0.1:" + port);
                mcpHeaders.put("Sec-Fetch-Site", bad);
                var rMcp = TestSupport.request(port, "POST", "/mcp", mcpHeaders, mcpDiscoverBody());
                assertEquals(403, rMcp.status, "POST /mcp with Sec-Fetch-Site=" + bad + " must be 403");
            }
        }
    }

    @Test
    void everyResponseIncludesFramingProtectionHeaders() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();

            // 200 on /, /api read, /api write, /mcp
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/"));
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/api/secApp/ping"));
            TestSupport.assertFramingHeaders(TestSupport.postJson(port, "/api/secApp/echo", "{\"text\":\"ok\"}"));
            TestSupport.assertFramingHeaders(TestSupport.request(port, "POST", "/mcp",
                    mcpDiscoverHeaders("127.0.0.1:" + port), mcpDiscoverBody()));

            // 400 Problem & bad input
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/api/secApp/problem"));
            TestSupport.assertFramingHeaders(TestSupport.postJson(port, "/api/secApp/echo", "{}"));

            // 403 Host / Origin
            TestSupport.assertFramingHeaders(TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Host", "evil.com:" + port), null));
            TestSupport.assertFramingHeaders(TestSupport.request(port, "GET", "/api/secApp/ping",
                    Map.of("Origin", "http://evil.com"), null));

            // 404 unknown action
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/api/noSuchAction"));

            // 405 wrong method
            TestSupport.assertFramingHeaders(TestSupport.postJson(port, "/api/secApp/ping", "{}"));
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/mcp"));

            // 415 wrong content type
            TestSupport.assertFramingHeaders(TestSupport.request(port, "POST", "/api/secApp/echo",
                    Map.of("Content-Type", "text/plain"), "{\"text\":\"x\"}".getBytes(StandardCharsets.UTF_8)));

            // 500 unexpected exception
            TestSupport.assertFramingHeaders(TestSupport.get(port, "/api/secApp/crash"));
        }
    }

    @Test
    void writesAndMcpRequireApplicationJsonContentTypeOtherwise415() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();
            byte[] writeBody = "{\"text\":\"hi\"}".getBytes(StandardCharsets.UTF_8);

            // Missing Content-Type -> 415
            assertEquals(415, TestSupport.request(port, "POST", "/api/secApp/echo", Map.of(), writeBody).status);

            // Non-JSON Content-Types -> 415
            for (String ct : List.of("text/plain", "application/x-www-form-urlencoded", "text/html")) {
                assertEquals(415, TestSupport.request(port, "POST", "/api/secApp/echo",
                        Map.of("Content-Type", ct), writeBody).status, "Write with " + ct + " must be 415");

                Map<String, String> mcpBad = mcpDiscoverHeaders("127.0.0.1:" + port);
                mcpBad.put("Content-Type", ct);
                assertEquals(415, TestSupport.request(port, "POST", "/mcp", mcpBad, mcpDiscoverBody()).status,
                        "MCP with " + ct + " must be 415");
            }

            // Missing Content-Type on /mcp -> 415
            Map<String, String> mcpMissingCt = mcpDiscoverHeaders("127.0.0.1:" + port);
            mcpMissingCt.remove("Content-Type");
            assertEquals(415, TestSupport.request(port, "POST", "/mcp", mcpMissingCt, mcpDiscoverBody()).status);

            // Valid application/json variants succeed
            for (String ct : List.of("application/json", "application/json; charset=utf-8", "APPLICATION/JSON")) {
                assertEquals(200, TestSupport.request(port, "POST", "/api/secApp/echo",
                        Map.of("Content-Type", ct), writeBody).status, "Write with " + ct + " must succeed");
            }
        }
    }

    @Test
    void jsonBodyLimitOf1MbIsEnforcedWhileReadingIncludingChunkedBodies() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();

            // Exactly 2^20 bytes pass, one more does not
            int frame = "{\"text\":\"\"}".length();
            assertEquals(200, TestSupport.postJson(port, "/api/secApp/echo",
                    "{\"text\":\"" + "a".repeat((1 << 20) - frame) + "\"}").status);
            assertEquals(413, TestSupport.postJson(port, "/api/secApp/echo",
                    "{\"text\":\"" + "a".repeat((1 << 20) - frame + 1) + "\"}").status);

            // 1. Over 1 MiB with Content-Length -> 413
            byte[] over1Mb = ("{\"text\":\"" + "a".repeat(1_100_000) + "\"}").getBytes(StandardCharsets.UTF_8);
            var clRes = TestSupport.request(port, "POST", "/api/secApp/echo",
                    Map.of("Content-Type", "application/json"), over1Mb);
            assertEquals(413, clRes.status, "Body > 1 MB with Content-Length must return 413");
            TestSupport.assertFramingHeaders(clRes);

            // 2. Over 1 MiB with Transfer-Encoding: chunked (no Content-Length) -> 413
            var chunkedOver = TestSupport.postChunked(port, "/api/secApp/echo",
                    Map.of("Content-Type", "application/json"), over1Mb, 32_768);
            assertEquals(413, chunkedOver.status, "Chunked body > 1 MB must return 413");
            TestSupport.assertFramingHeaders(chunkedOver);

            // 3. Over 1 MiB with Transfer-Encoding: chunked on /mcp -> 413
            byte[] mcpOver = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":{\"pad\":\""
                    + "b".repeat(1_100_000) + "\"}}").getBytes(StandardCharsets.UTF_8);
            var mcpChunkedOver = TestSupport.postChunked(port, "/mcp",
                    mcpDiscoverHeaders("127.0.0.1:" + port), mcpOver, 32_768);
            assertEquals(413, mcpChunkedOver.status, "Chunked /mcp body > 1 MB must return 413");

            // 4. Under 1 MB (~900 KB) with Transfer-Encoding: chunked -> 200
            String payload900k = "c".repeat(900_000);
            byte[] under1Mb = ("{\"text\":\"" + payload900k + "\"}").getBytes(StandardCharsets.UTF_8);
            var chunkedOk = TestSupport.postChunked(port, "/api/secApp/echo",
                    Map.of("Content-Type", "application/json"), under1Mb, 32_768);
            assertEquals(200, chunkedOk.status, "Chunked body under 1 MB must succeed, got: " + chunkedOk.status);
            assertEquals(payload900k.length(), TestSupport.Json.asString(chunkedOk.json()).length());
        }
    }

    @Test
    void bytesThatAreNotUtf8AreRefused() throws Exception {
        try (var app = Server.start(new SecApp())) {
            byte[] body = "{\"text\":\"\u00ff\u00fe\"}".getBytes(StandardCharsets.ISO_8859_1);
            TestSupport.assertErrorJson(TestSupport.request(app.port(), "POST", "/api/secApp/echo",
                    Map.of("Content-Type", "application/json"), body), 400, "UTF-8");
        }
    }

    @Test
    void theJdkServerGetsItsTimeAndConnectionLimits() throws Exception {
        var open = new ArrayList<Socket>();
        try (var app = Server.start(new SecApp())) {
            // The times and full 2048 socket ceiling are checked via system properties;
            // also verify that opening past the old 256 ceiling still serves /health.
            assertEquals("30", System.getProperty("sun.net.httpserver.maxReqTime"));
            assertEquals("600", System.getProperty("sun.net.httpserver.maxRspTime"));
            assertEquals("2048", System.getProperty("jdk.httpserver.maxConnections"));

            for (int i = 0; i < 300; i++) open.add(new Socket("127.0.0.1", app.port()));
            assertEquals(200, TestSupport.get(app.port(), "/health").status,
                    "/health must stay responsive with 300 open connections");
        } finally {
            for (var socket : open) socket.close();
        }
    }

    @Test
    void jsonDepthOver64RefusedInAndOut() throws Exception {
        // Test deep array/object rejected on input even for a simple action
        try (var app = Server.start(new SecApp())) {
            String deepArrays = "{\"text\":" + "[".repeat(70) + "]".repeat(70) + "}";
            var res = TestSupport.postJson(app.port(), "/api/secApp/echo", deepArrays);
            assertEquals(400, res.status, "JSON input deeper than 64 must be refused with 400");

            String deepMcp = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\",\"params\":"
                    + "{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
                    + "\"io.modelcontextprotocol/clientCapabilities\":{}},\"deep\":"
                    + "[".repeat(70) + "]".repeat(70) + "}}";
            var mcpRes = TestSupport.request(app.port(), "POST", "/mcp",
                    mcpDiscoverHeaders("127.0.0.1:" + app.port()),
                    deepMcp.getBytes(StandardCharsets.UTF_8));
            assertTrue(mcpRes.status == 400
                            || (mcpRes.status == 200 && mcpRes.jsonObject().containsKey("error")
                            && !mcpRes.jsonObject().containsKey("result")),
                    "Deep JSON on /mcp must be refused, got: " + mcpRes.status + " " + mcpRes.body());
        }

        // Test recursive record depth <= 64 accepted, depth > 64 refused both IN and OUT
        try (var app = Server.start(new DepthApp())) {
            // The arguments object is one level, so 63 nodes inside it make 64
            String shallowNode = "{\"node\":" + nestedNodeJson(63) + "}";
            var okIn = TestSupport.postJson(app.port(), "/api/depthApp/acceptNode", shallowNode);
            assertEquals(200, okIn.status, okIn.body());
            assertEquals(63, TestSupport.Json.asInt(okIn.json()));

            String deepNode = "{\"node\":" + nestedNodeJson(64) + "}";
            var failIn = TestSupport.postJson(app.port(), "/api/depthApp/acceptNode", deepNode);
            assertEquals(400, failIn.status, "Recursive JSON depth > 64 must be refused with 400");

            var okOut = TestSupport.get(app.port(), "/api/depthApp/buildNode?depth=64");
            assertEquals(200, okOut.status, okOut.body());

            var failOut = TestSupport.get(app.port(), "/api/depthApp/buildNode?depth=65");
            assertEquals(500, failOut.status, "Output JSON depth > 64 must be refused (500), got: " + failOut.status);
        }
    }

    @Test
    void duplicateJsonKeysAndExtremeExponentsRefused() throws Exception {
        try (var app = Server.start(new SecApp())) {
            int port = app.port();

            // Duplicate top-level key
            var dupTop = TestSupport.postJson(port, "/api/secApp/echo", "{\"text\":\"first\",\"text\":\"second\"}");
            assertEquals(400, dupTop.status, "Duplicate top-level JSON key must be refused with 400");

            // Duplicate nested key
            var dupNested = TestSupport.postJson(port, "/api/secApp/echoPair",
                    "{\"pair\":{\"a\":\"one\",\"a\":\"two\",\"b\":\"three\"}}");
            assertEquals(400, dupNested.status, "Duplicate nested JSON key must be refused with 400");

            // Duplicate key on /mcp
            String dupMcp = "{\"jsonrpc\":\"2.0\",\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"server/discover\","
                    + "\"params\":{\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"2026-07-28\","
                    + "\"io.modelcontextprotocol/clientCapabilities\":{}}}}";
            var dupMcpRes = TestSupport.request(port, "POST", "/mcp",
                    mcpDiscoverHeaders("127.0.0.1:" + port), dupMcp.getBytes(StandardCharsets.UTF_8));
            assertTrue(dupMcpRes.status == 400
                            || (dupMcpRes.status == 200 && dupMcpRes.jsonObject().containsKey("error")
                            && !dupMcpRes.jsonObject().containsKey("result")),
                    "Duplicate key on /mcp must be refused, got: " + dupMcpRes.status + " " + dupMcpRes.body());

            // Number exponents beyond +/-1000 refused
            assertEquals(400, TestSupport.postJson(port, "/api/secApp/echoDecimal", "{\"amount\":1e1001}").status,
                    "Exponent > 1000 must be refused");
            assertEquals(400, TestSupport.postJson(port, "/api/secApp/echoDecimal", "{\"amount\":1e-1001}").status,
                    "Exponent < -1000 must be refused");

            // A number may have 1,100 characters
            assertEquals(200, TestSupport.postJson(port, "/api/secApp/echoDecimal",
                    "{\"amount\":\"" + "9".repeat(1100) + "\"}").status);
            TestSupport.assertErrorJson(TestSupport.postJson(port, "/api/secApp/echoDecimal",
                    "{\"amount\":" + "9".repeat(1101) + "}"), 400, "too many digits");

            // Exponents within +/-1000 accepted for BigDecimal
            assertEquals(200, TestSupport.postJson(port, "/api/secApp/echoDecimal", "{\"amount\":\"1e1000\"}").status,
                    "Exponent +1000 should be allowed");
            assertEquals(200, TestSupport.postJson(port, "/api/secApp/echoDecimal", "{\"amount\":\"1e-1000\"}").status,
                    "Exponent -1000 should be allowed");
        }
    }

    @Test
    void nanInfinityAndOversizedNumbersAreNeverWrittenToHttpOrSavedLists() throws Exception {
        try (var app = Server.start(new SecApp())) {
            for (String path : List.of("/api/secApp/returnHugeExponent", "/api/secApp/returnTooManyDigits")) {
                assertEquals(500, TestSupport.get(app.port(), path).status, path);
            }
            for (String path : List.of("/api/secApp/returnNan", "/api/secApp/returnPosInf", "/api/secApp/returnNegInf")) {
                var res = TestSupport.get(app.port(), path);
                assertEquals(500, res.status, path + " must refuse writing NaN/Infinity with 500");
                assertFalse(res.body().contains("NaN"), "Response must never contain NaN");
                assertFalse(res.body().contains("Infinity"), "Response must never contain Infinity");
            }
        }

        // A write whose answer fails is undone too
        try (var app = Server.make("create table metric(name text not null, value float8 not null)").startAndDrop(new Object() {
            @Read(EVERYONE)
            public int count() { return Db.one(int.class, "select count(*) from metric"); }

            @Write(EVERYONE)
            public void addNan() { Db.run("insert into metric values('bad', ?)", Double.NaN); }

            @Write(EVERYONE)
            public double addThenAnswerNan() {
                Db.run("insert into metric values('undone', 2.0)");
                return Double.NaN;
            }
        })) {
            assertEquals(500, TestSupport.postJson(app.port(), "/api/securityAndLimitsTest/addNan", "{}").status);
            assertEquals(500, TestSupport.postJson(app.port(), "/api/securityAndLimitsTest/addThenAnswerNan", "{}").status);
            assertEquals("0", TestSupport.get(app.port(), "/api/securityAndLimitsTest/count").body());
        }
    }

    private static String nestedNodeJson(int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth - 1; i++) {
            sb.append("{\"next\":");
        }
        sb.append("{}");
        for (int i = 0; i < depth - 1; i++) {
            sb.append("}");
        }
        return sb.toString();
    }

    private static Map<String, String> mcpDiscoverHeaders(String host) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Host", host);
        h.put("Content-Type", "application/json");
        h.put("Accept", "application/json, text/event-stream");
        h.put("MCP-Protocol-Version", "2026-07-28");
        h.put("Mcp-Method", "server/discover");
        return h;
    }

    private static byte[] mcpDiscoverBody() {
        return """
                {
                  "jsonrpc": "2.0",
                  "id": 1,
                  "method": "server/discover",
                  "params": {
                    "_meta": {
                      "io.modelcontextprotocol/protocolVersion": "2026-07-28",
                      "io.modelcontextprotocol/clientCapabilities": {}
                    }
                  }
                }
                """.getBytes(StandardCharsets.UTF_8);
    }

    private static InetAddress findNonLoopbackIpv4() throws IOException {
        Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
        while (ifaces != null && ifaces.hasMoreElements()) {
            NetworkInterface iface = ifaces.nextElement();
            if (!iface.isUp() || iface.isLoopback()) continue;
            Enumeration<InetAddress> addrs = iface.getInetAddresses();
            while (addrs.hasMoreElements()) {
                InetAddress addr = addrs.nextElement();
                if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                    return addr;
                }
            }
        }
        return null;
    }
}
