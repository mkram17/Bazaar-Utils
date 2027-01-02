package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central registry for per-product order book data, keyed by Bazaar product ID.
 *
 * <p>Entries are created lazily via {@link #getOrCreate} on first write. Sources that may
 * encounter an unknown product (fills, cancels) use {@link #get} and no-op on {@code null}.
 * Sources that own the write (placements, snapshots) use {@link #getOrCreate}.
 */
@NullMarked
public final class BazaarDataRegistry {
    private static final ConcurrentHashMap<String, ProductData> REGISTRY = new ConcurrentHashMap<>();

    private static final GenerationKeyed.Counter MARKET_GENERATION = GenerationKeyed.counter();

    private BazaarDataRegistry() {}

    // ── Registry Lookups ─────────────────────────────────────────────────────

    /** Returns the data for {@code productId}, creating and registering an empty entry if none exists yet. */
    public static ProductData getOrCreate(String productId) {
        return REGISTRY.computeIfAbsent(productId, ProductData::new);
    }

    /** Returns the data for {@code productId}, or {@code null} if never seen. */
    public static @Nullable ProductData get(String productId) {
        return REGISTRY.get(productId);
    }

    /** Unmodifiable view of every product ID currently loaded in the registry. */
    public static Set<String> productIds() {
        return Collections.unmodifiableSet(REGISTRY.keySet());
    }

    // ── Market Generation ────────────────────────────────────────────────────

    /** Pull-only generation advancing whenever any product's tradable book changes or a new product registers. */
    public static Generation generation() {
        return Generation.of(MARKET_GENERATION);
    }

    /** Advances the market-wide pull generation after a committed book or registry membership change. */
    public static void bumpGeneration() {
        MARKET_GENERATION.bump();
    }
}
