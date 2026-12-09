package dev.bladejava.test;

import dev.bladejava.Cache;
import dev.bladejava.Job;
import dev.bladejava.Read;
import dev.bladejava.Write;
import dev.bladejava.internal.boot.Server;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static dev.bladejava.Who.ADMIN;
import static dev.bladejava.Who.EVERYONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies dev.bladejava.Cache TTL/LRU/thread-safety behavior and Rules startup check integration. */
class CacheTest {

    @Test
    void getPutInvalidateClearAndLruEvictionWork() {
        var cache = Cache.<String, Integer>of(2, Duration.ofMinutes(1));
        var loads = new AtomicInteger();

        assertEquals(Optional.empty(), cache.getIfPresent("a"));
        assertEquals(1, cache.get("a", loads::incrementAndGet));
        assertEquals(1, cache.get("a", loads::incrementAndGet));
        assertEquals(1, loads.get());
        assertEquals(Optional.of(1), cache.getIfPresent("a"));

        cache.put("b", 2);
        // Access "a" so "b" becomes least recently used.
        assertEquals(Optional.of(1), cache.getIfPresent("a"));
        cache.put("c", 3);
        assertEquals(Optional.of(1), cache.getIfPresent("a"));
        assertEquals(Optional.empty(), cache.getIfPresent("b"), "LRU entry 'b' should be evicted");
        assertEquals(Optional.of(3), cache.getIfPresent("c"));

        cache.invalidate("a");
        assertEquals(Optional.empty(), cache.getIfPresent("a"));

        cache.clear();
        assertEquals(Optional.empty(), cache.getIfPresent("c"));
    }

    @Test
    void entriesExpireAfterTtlAndValidationRejectsBadArguments() throws Exception {
        var cache = Cache.<String, Integer>of(10, Duration.ofMillis(60));
        var loads = new AtomicInteger();

        assertEquals(1, cache.get("k", loads::incrementAndGet));
        assertEquals(1, cache.get("k", loads::incrementAndGet));
        Thread.sleep(90);
        assertEquals(Optional.empty(), cache.getIfPresent("k"));
        assertEquals(2, cache.get("k", loads::incrementAndGet));

        assertThrows(IllegalArgumentException.class, () -> Cache.of(0, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> Cache.of(-1, Duration.ofSeconds(1)));
        assertThrows(IllegalArgumentException.class, () -> Cache.of(10, Duration.ZERO));
        assertThrows(IllegalArgumentException.class, () -> Cache.of(10, Duration.ofSeconds(-1)));
    }

    @Test
    void slowLoaderDoesNotBlockOtherKeysAndConcurrentAccessIsSafe() throws Exception {
        var cache = Cache.<String, String>of(64, Duration.ofSeconds(5));
        cache.put("fast", "ready");
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        var slow = CompletableFuture.supplyAsync(() -> cache.get("slow", () -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "done";
        }));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertEquals(Optional.of("ready"), cache.getIfPresent("fast"));
        release.countDown();
        assertEquals("done", slow.get(5, TimeUnit.SECONDS));
    }

    private final AtomicInteger catalogLoads = new AtomicInteger();

    class CachedCatalog {
        final Cache<String, String> prices = Cache.of(100, Duration.ofMillis(70));

        @Read(EVERYONE)
        String price(String sku) {
            return prices.get(sku, () -> sku + "#" + catalogLoads.incrementAndGet());
        }

        @Write(EVERYONE)
        void refresh(String sku) {
            prices.invalidate(sku);
        }
    }

    @Test
    void finalCacheFieldPassesRulesAndExpiresByTtlWhileNonFinalAndJobBodyUsageFail() throws Exception {
        catalogLoads.set(0);
        try (var blade = Server.start(new CachedCatalog())) {
            String first = TestSupport.get(blade.port(), "/api/cachedCatalog/price?sku=pro").body();
            String second = TestSupport.get(blade.port(), "/api/cachedCatalog/price?sku=pro").body();
            assertEquals(first, second, "Cache hit should return same value within TTL");

            // Invalidation from @Write transaction works.
            assertEquals(204, TestSupport.postJson(blade.port(), "/api/cachedCatalog/refresh", "{\"sku\":\"pro\"}").status);
            String afterInvalidate = TestSupport.get(blade.port(), "/api/cachedCatalog/price?sku=pro").body();
            assertEquals("\"pro#2\"", afterInvalidate);

            // Expiry after TTL triggers fresh load.
            Thread.sleep(100);
            String afterTtl = TestSupport.get(blade.port(), "/api/cachedCatalog/price?sku=pro").body();
            assertEquals("\"pro#3\"", afterTtl);
        }

        // Counter-proof: non-final Cache field still stops startup.
        var nonFinal = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            Cache<String, String> bad = Cache.of(10, Duration.ofSeconds(10));

            @Read(EVERYONE)
            String read() {
                return bad.get("a", () -> "b");
            }
        }).close());
        assertTrue(nonFinal.getMessage().contains("is not final"), nonFinal.getMessage());

        // Counter-proof: using Cache directly in a Job body stops startup.
        var inJobBody = assertThrows(IllegalStateException.class, () -> Server.start(new Object() {
            final Cache<String, String> cache = Cache.of(10, Duration.ofSeconds(10));

            @Write(ADMIN)
            String run(Job job) {
                return cache.get("a", () -> "b");
            }
        }).close());
        assertTrue(inJobBody.getMessage().contains("empty after a restart"), inJobBody.getMessage());
    }
}
