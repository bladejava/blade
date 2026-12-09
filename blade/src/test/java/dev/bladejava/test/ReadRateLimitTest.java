package dev.bladejava.test;

import dev.bladejava.Read;
import dev.bladejava.internal.boot.Server;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ANY_USER;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReadRateLimitTest {

    static class LimitedReads {
        @Read(value = EVERYONE, limit = "2/minute")
        String search(String q) {
            return "hit:" + q;
        }

        @Read(value = ANY_USER, limit = "2/minute, 3/minute for all")
        String catalog() {
            return "ok";
        }
    }

    static class BadReadLimit {
        @Read(value = EVERYONE, limit = "not-a-limit")
        String broken() {
            return "no";
        }
    }

    private static TestSupport.RawResponse get(int port, String path, Map<String, String> headers) throws Exception {
        var sb = new StringBuilder("GET ").append(path).append(" HTTP/1.1\r\nHost: 127.0.0.1:").append(port).append("\r\n");
        for (var e : headers.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        return TestSupport.rawExchange(port, sb.toString());
    }

    @Test
    void readLimitReturns429OnExceededCallsAndSupportsGlobalLid() throws Exception {
        var db = Server.make().proxies(1);
        try (var blade = db.run(new LimitedReads())) {
            // Per-IP limit: 2/minute -> 3rd call returns 429 rate_limited
            var ip1 = Map.of("X-Forwarded-For", "198.51.100.10");
            assertEquals(200, get(blade.port(), "/api/limitedReads/search?q=a", ip1).status);
            assertEquals(200, get(blade.port(), "/api/limitedReads/search?q=b", ip1).status);
            var third = get(blade.port(), "/api/limitedReads/search?q=c", ip1);
            assertEquals(429, third.status, third.body());
            assertEquals("rate_limited", TestSupport.Json.asString(third.jsonObject().get("code")));

            // Another IP still gets its own quota
            var ip2 = Map.of("X-Forwarded-For", "198.51.100.11");
            assertEquals(200, get(blade.port(), "/api/limitedReads/search?q=d", ip2).status);

            // Global lid: 2/minute per user, 3/minute for all
            var alice = blade.signIn("Alice");
            var bob = blade.signIn("Bob");
            assertEquals(200, get(blade.port(), "/api/limitedReads/catalog", Map.of("Authorization", "Bearer " + alice, "X-Forwarded-For", "198.51.100.20")).status);
            assertEquals(200, get(blade.port(), "/api/limitedReads/catalog", Map.of("Authorization", "Bearer " + alice, "X-Forwarded-For", "198.51.100.20")).status);
            assertEquals(429, get(blade.port(), "/api/limitedReads/catalog", Map.of("Authorization", "Bearer " + alice, "X-Forwarded-For", "198.51.100.20")).status);
            assertEquals(200, get(blade.port(), "/api/limitedReads/catalog", Map.of("Authorization", "Bearer " + bob, "X-Forwarded-For", "198.51.100.21")).status);
            assertEquals(429, get(blade.port(), "/api/limitedReads/catalog", Map.of("Authorization", "Bearer " + bob, "X-Forwarded-For", "198.51.100.21")).status);
        } finally {
            db.drop();
        }
    }

    @Test
    void invalidReadLimitStopsStartup() {
        var error = assertThrows(IllegalStateException.class, () -> {
            try (var ignored = Server.start(new BadReadLimit())) {
                // should fail at startup
            }
        });
        assertTrue(error.getMessage().contains("not-a-limit") || error.getMessage().toLowerCase().contains("limit"),
                error.getMessage());
    }
}
