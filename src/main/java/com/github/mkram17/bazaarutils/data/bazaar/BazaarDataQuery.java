package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

/**
 * Entry point for reading the live Bazaar order book.
 *
 * <p>Callers obtain a product-scoped {@link ProductBook} via {@link #product(String)} (for
 * registry-backed lookups) or {@link #of(ProductData)} (when holding a live book reference
 * directly). Distinguishing an unloaded/unknown product from an empty book side happens once
 * at {@link #product(String)}.
 */
public final class BazaarDataQuery {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarDataQuery.class);

    private BazaarDataQuery() {}

    /** Resolves {@code productId} to a live {@link ProductBook}, or empty if unknown or not yet loaded. */
    public static @NotNull Optional<ProductBook> product(@Nullable String productId) {
        if (productId == null || productId.isBlank()) return Optional.empty();

        ProductData data = BazaarDataRegistry.get(productId);
        if (data != null) return Optional.of(new ProductBook(data));

        if (!ProductInfo.isValidProductId(productId)) {
            LOG.debug("Query skipped — invalid product ID: {}", productId);
        }

        return Optional.empty();
    }

    /** Wraps an already-resolved {@link ProductData} reference without touching {@link BazaarDataRegistry}. */
    public static @NotNull ProductBook of(@NotNull ProductData data) {
        return new ProductBook(data);
    }

    /** Unmodifiable view of all product IDs currently loaded in the registry. */
    public static @NotNull Set<String> loadedProductIds() {
        return BazaarDataRegistry.productIds();
    }
}
