package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.Request;
import dev.bladejava.internal.boot.Server;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrustedIpHeaderTest {

    static class EchoIp {
        @Read(value = EVERYONE, limit = "2/minute")
        String whoami(Request request) {
            return request.ip();
        }
    }

    private static TestSupport.RawResponse get(int port, Map<String, String> headers) throws Exception {
        var sb = new StringBuilder("GET /api/echoIp/whoami HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        for (var e : headers.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    @Test
    void trustedIpHeaderPreferredWhenProxiesConfiguredAndFallsBackToXff() throws Exception {
        var db = Server.make()
                .proxies(1)
                .env(Map.of("BLADE_IP_HEADER", "CF-Connecting-IP"));
        try (var blade = db.run(new EchoIp())) {
            // Prefers CF-Connecting-IP over X-Forwarded-For
            var r1 = get(blade.port(), Map.of("CF-Connecting-IP", "198.51.100.42", "X-Forwarded-For", "203.0.113.9"));
            assertEquals(200, r1.status, r1.body());
            assertEquals("\"198.51.100.42\"", r1.body());

            // Cleans comma-separated list, whitespace, and port
            var r2 = get(blade.port(), Map.of("CF-Connecting-IP", " 203.0.113.7:54321 , 10.0.0.1 "));
            assertEquals(200, r2.status, r2.body());
            assertEquals("\"203.0.113.7\"", r2.body());

            // Handles bracketed IPv6 with port
            var r3 = get(blade.port(), Map.of("CF-Connecting-IP", "[2001:db8::1]:443"));
            assertEquals(200, r3.status, r3.body());
            assertEquals("\"2001:db8::1\"", r3.body());

            // Falls back to X-Forwarded-For when configured header is absent or blank
            var r4 = get(blade.port(), Map.of("X-Forwarded-For", "198.51.100.99"));
            assertEquals(200, r4.status, r4.body());
            assertEquals("\"198.51.100.99\"", r4.body());

            // Rate limiter uses the extracted CF-Connecting-IP
            assertEquals(200, get(blade.port(), Map.of("CF-Connecting-IP", "198.51.100.42")).status);
            assertEquals(429, get(blade.port(), Map.of("CF-Connecting-IP", "198.51.100.42")).status);
        } finally {
            db.drop();
        }
    }

    @Test
    void trustedIpHeaderIgnoredWhenProxiesIsZeroToPreventSpoofing() throws Exception {
        var db = Server.make()
                .proxies(0)
                .env(Map.of("BLADE_IP_HEADER", "CF-Connecting-IP"));
        try (var blade = db.run(new EchoIp())) {
            var r1 = get(blade.port(), Map.of("CF-Connecting-IP", "198.51.100.42", "X-Forwarded-For", "203.0.113.9"));
            assertEquals(200, r1.status, r1.body());
            assertEquals("\"127.0.0.1\"", r1.body());
        } finally {
            db.drop();
        }
    }

    @Test
    void invalidIpHeaderNameStopsStartup() {
        var db = Server.make()
                .proxies(1)
                .env(Map.of("BLADE_IP_HEADER", "Bad Header:Name"));
        try {
            var error = assertThrows(IllegalStateException.class, () -> {
                try (var ignored = db.run(new EchoIp())) {
                    // should fail at startup
                }
            });
            assertTrue(error.getMessage().contains("BLADE_IP_HEADER"), error.getMessage());
        } finally {
            db.drop();
        }
    }
}
