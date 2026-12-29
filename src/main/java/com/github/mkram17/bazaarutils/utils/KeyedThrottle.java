package com.github.mkram17.bazaarutils.utils;

import com.google.common.base.Ticker;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Bounded, thread-safe per-key monotonic rate limiter backed by a Guava {@link LoadingCache}
 * and {@link Ticker}. Returns an algebraic {@link Permit} rather than sentinel integers.
 */
public final class KeyedThrottle<K> {
    private final @NotNull Ticker ticker;
    private final @NotNull LongSupplier wallClockMs;
    private final @NotNull LoadingCache<K, Slot> slots;

    public KeyedThrottle(int maxKeys, @NotNull Ticker ticker) {
        this(maxKeys, ticker, System::currentTimeMillis);
    }

    public KeyedThrottle(int maxKeys, @NotNull Ticker ticker, @NotNull LongSupplier wallClockMs) {
        if (maxKeys <= 0) {
            throw new IllegalArgumentException("KeyedThrottle maxKeys must be positive: " + maxKeys);
        }
        this.ticker = ticker;
        this.wallClockMs = wallClockMs;
        this.slots = CacheBuilder.newBuilder()
                .maximumSize(maxKeys)
                .build(CacheLoader.from(ignored -> new Slot()));
    }

    public static <K> @NotNull KeyedThrottle<K> system(int maxKeys) {
        return new KeyedThrottle<>(maxKeys, Ticker.systemTicker());
    }

    public @NotNull Permit tryAcquire(@NotNull K key, @NotNull Duration interval) {
        long intervalNanos = Math.max(0L, interval.toNanos());
        return slots.getUnchecked(key).tryAcquire(ticker.read(), intervalNanos, wallClockMs);
    }

    public void reset(@NotNull K key) {
        slots.invalidate(key);
    }

    public long lastAllowedWallMs(@NotNull K key) {
        Slot slot = slots.getIfPresent(key);
        return slot == null ? 0L : slot.lastAllowedWallMs();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public sealed interface Permit permits Permit.Allowed, Permit.Suppressed {
        default boolean isAllowed() {
            return this instanceof Allowed;
        }

        default void ifAllowed(@NotNull Consumer<Allowed> action) {
            if (this instanceof Allowed allowed) {
                action.accept(allowed);
            }
        }

        default <R> @NotNull Optional<R> mapAllowed(@NotNull Function<Allowed, R> mapper) {
            return this instanceof Allowed allowed
                    ? Optional.ofNullable(mapper.apply(allowed))
                    : Optional.empty();
        }

        record Allowed(int suppressedBefore) implements Permit {
            public @NotNull String annotate(@NotNull String message) {
                return suppressedBefore > 0
                        ? message + " (+" + suppressedBefore + " suppressed)"
                        : message;
            }
        }

        record Suppressed() implements Permit {
            public static final @NotNull Suppressed INSTANCE = new Suppressed();
        }
    }

    private static final class Slot {
        private long lastEmitNanos;
        private volatile long lastAllowedWallMs;
        private boolean initialized;
        private int suppressed;

        synchronized @NotNull Permit tryAcquire(long nowNanos, long intervalNanos, @NotNull LongSupplier wallClockMs) {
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
