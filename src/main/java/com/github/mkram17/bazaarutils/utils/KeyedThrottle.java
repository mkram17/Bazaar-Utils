package com.github.mkram17.bazaarutils.utils;

import com.google.common.base.Ticker;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import org.jspecify.annotations.NullMarked;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Bounded, thread-safe per-key monotonic rate limiter backed by a Guava {@link LoadingCache}
 * and {@link Ticker}. Returns an algebraic {@link Permit} rather than sentinel integers.
 */
@NullMarked
public final class KeyedThrottle<K> {
    private final Ticker ticker;
    private final LongSupplier wallClockMs;
    private final LoadingCache<K, Slot> slots;

    public KeyedThrottle(int maxKeys, Ticker ticker) {
        this(maxKeys, ticker, System::currentTimeMillis);
    }

    public KeyedThrottle(int maxKeys, Ticker ticker, LongSupplier wallClockMs) {
        if (maxKeys <= 0) {
            throw new IllegalArgumentException("KeyedThrottle maxKeys must be positive: " + maxKeys);
        }

        this.ticker = ticker;
        this.wallClockMs = wallClockMs;
        this.slots = CacheBuilder.newBuilder()
                .maximumSize(maxKeys)
                .build(CacheLoader.from(ignored -> new Slot()));
    }

    public static <K> KeyedThrottle<K> system(int maxKeys) {
        return new KeyedThrottle<>(maxKeys, Ticker.systemTicker());
    }

    public Permit tryAcquire(K key, Duration interval) {
        long intervalNanos = Math.max(0L, interval.toNanos());

        return slots.getUnchecked(key).tryAcquire(ticker.read(), intervalNanos, wallClockMs);
    }

    public void reset(K key) {
        slots.invalidate(key);
    }

    public long lastAllowedWallMs(K key) {
        Slot slot = slots.getIfPresent(key);

        return slot == null ? 0L : slot.lastAllowedWallMs();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public sealed interface Permit permits Permit.Allowed, Permit.Suppressed {
        default boolean isAllowed() {
            return this instanceof Allowed;
        }

        default void ifAllowed(Consumer<Allowed> action) {
            if (this instanceof Allowed allowed) {
                action.accept(allowed);
            }
        }

        default <R> Optional<R> mapAllowed(Function<Allowed, R> mapper) {
            return this instanceof Allowed allowed
                    ? Optional.of(mapper.apply(allowed))
                    : Optional.empty();
        }

        record Allowed(int suppressedBefore) implements Permit {
            public String annotate(String message) {
                return suppressedBefore > 0
                        ? message + " (+" + suppressedBefore + " suppressed)"
                        : message;
            }
        }

        record Suppressed() implements Permit {
            public static final Suppressed INSTANCE = new Suppressed();
        }
    }

    private static final class Slot {
        private long lastEmitNanos;
        private volatile long lastAllowedWallMs;
        private boolean initialized;
        private int suppressed;

        synchronized Permit tryAcquire(long nowNanos, long intervalNanos, LongSupplier wallClockMs) {
            if (!initialized || (nowNanos - lastEmitNanos) >= intervalNanos) {
                initialized = true;
                lastEmitNanos = nowNanos;
                lastAllowedWallMs = wallClockMs.getAsLong();

                int count = suppressed;
                suppressed = 0;

                return new Permit.Allowed(count);
            }

            suppressed++;

            return Permit.Suppressed.INSTANCE;
        }

        long lastAllowedWallMs() {
            return lastAllowedWallMs;
        }
    }
}
