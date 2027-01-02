package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

/**
 * Entry point for reading the live Bazaar order book.
 *
 * <p>Callers obtain a product-scoped {@link ProductBook} via {@link #product(String)} (for
 * registry-backed lookups) or {@link #of(ProductData)} (when holding a live book reference
 * directly). Pull-only invalidation stamps are available via {@link #generation()} and
 * {@link #generation(String)}.
 */
@NullMarked
public final class BazaarDataQuery {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarDataQuery.class);

    private BazaarDataQuery() {}

    /** Resolves {@code productId} to a live {@link ProductBook}, or empty if unknown or not yet loaded. */
    public static Optional<ProductBook> product(@Nullable String productId) {
        if (productId == null || productId.isBlank()) return Optional.empty();

        ProductData data = BazaarDataRegistry.get(productId);
        if (data != null) return Optional.of(data.getBookView());

        if (!ProductInfo.isValidProductId(productId)) {
            LOG.debug("Query skipped — invalid product ID: {}", productId);
        }

        return Optional.empty();
    }

    /** Wraps an already-resolved {@link ProductData} reference without touching {@link BazaarDataRegistry}. */
    public static ProductBook of(ProductData data) {
        return data.getBookView();
    }

    /** Unmodifiable view of all product IDs currently loaded in the registry. */
    public static Set<String> loadedProductIds() {
        return BazaarDataRegistry.productIds();
    }

    /** Pull-only generation advancing whenever any product's tradable book changes or a new product registers. */
    public static Generation generation() {
        return BazaarDataRegistry.generation();
    }

    /** Pull-only generation scoped to {@code productId}'s tradable {@link ProductData#bookVersion()}. */
    public static Generation generation(String productId) {
        return Generation.of(() -> {
            ProductData data = BazaarDataRegistry.get(productId);
            return data != null ? data.bookVersion() : -1L;
        });
    }
}
