package dev.bladejava;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Lightweight, bounded, thread-safe in-process TTL/LRU cache for read-heavy, recomputable data
 * (such as pricing catalogs, JWKS keys, or external API metadata).
 *
 * <p>Entries live only in this process: they are lost on restart and are not shared across servers.
 * Declare it as a {@code final} field on an action class, just like {@code HttpClient}; anything that
 * must survive restarts or stay consistent across instances belongs in Postgres via {@link Db}.
 */
public final class Cache<K, V> {
    private record Item<V>(V value, long writtenAt) {}

    private final long ttlNanos;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private final LinkedHashMap<K, Item<V>> entries;

    Cache(int maxEntries, long ttlNanos, LongSupplier clock) {
        if (maxEntries <= 0) throw new IllegalArgumentException("maxEntries must be positive");
        if (ttlNanos <= 0) throw new IllegalArgumentException("ttl must be positive");
        this.ttlNanos = ttlNanos;
        this.clock = Objects.requireNonNull(clock, "clock");
        this.entries = new LinkedHashMap<>(Math.min(maxEntries, 16), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, Item<V>> eldest) {
                return size() > maxEntries;
            }
        };
    }

    /** Creates a bounded LRU cache whose entries expire after {@code ttl}. */
    public static <K, V> Cache<K, V> of(int maxEntries, Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isZero() || ttl.isNegative()) throw new IllegalArgumentException("ttl must be positive");
        long nanos;
        try {
            nanos = ttl.toNanos();
        } catch (ArithmeticException overflow) {
            nanos = Long.MAX_VALUE;
        }
        return new Cache<>(maxEntries, nanos, System::nanoTime);
    }

    /** Returns the cached value if present and not expired, otherwise computes, caches, and returns it. */
    public V get(K key, Supplier<V> loader) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(loader, "loader");
        var hit = getIfPresent(key);
        if (hit.isPresent()) return hit.get();
        V loaded = Objects.requireNonNull(loader.get(), "Cache loader returned null");
        put(key, loaded);
        return loaded;
    }

    /** Returns the cached value if present and not expired. */
    public Optional<V> getIfPresent(K key) {
        Objects.requireNonNull(key, "key");
        long now = clock.getAsLong();
        synchronized (lock) {
            var entry = entries.get(key);
            if (entry == null) return Optional.empty();
            if (now - entry.writtenAt >= ttlNanos) {
                entries.remove(key);
                return Optional.empty();
            }
            return Optional.of(entry.value);
        }
    }

    /** Stores {@code value} under {@code key}, resetting its TTL and evicting the least-recently-used entry if full. */
    public void put(K key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        long now = clock.getAsLong();
        synchronized (lock) {
            entries.put(key, new Item<>(value, now));
        }
    }

    /** Removes a single entry from the cache. */
    public void invalidate(K key) {
        Objects.requireNonNull(key, "key");
        synchronized (lock) {
            entries.remove(key);
        }
    }

    /** Removes all entries from the cache. */
    public void clear() {
        synchronized (lock) {
            entries.clear();
        }
    }
}
