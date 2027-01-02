package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;

import com.google.common.collect.ImmutableSortedMap;
import org.jetbrains.annotations.NotNull;

import static org.junit.jupiter.api.Assertions.*;

/** Domain-level JUnit assertions for {@link ProductData} and {@link PriceLevel} state. */
public final class BookAssertions {
    private BookAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void assertLevel(
            @NotNull PriceLevel<?> level,
            double expectedPrice,
            long expectedTotalVolume,
            int expectedOrderCount
    ) {
        assertEquals(expectedPrice, level.pricePerUnit(), 1e-6, "Unexpected level price");
        assertEquals(expectedTotalVolume, level.occupancy().totalVolume(), "Unexpected level totalVolume");
        assertEquals(expectedOrderCount, level.occupancy().orderCount(), "Unexpected level orderCount");
    }

    public static @NotNull PriceLevel<?> assertBestAsk(
            @NotNull ProductData productData,
            double expectedPrice,
            long expectedTotalVolume
    ) {
        ImmutableSortedMap<Double, PriceLevel<?>> asks = productData.tradableLevels(PriceType.INSTABUY);
        assertFalse(asks.isEmpty(), () -> "Expected non-empty ask side for " + productData.getProductId());
        PriceLevel<?> bestAsk = asks.firstEntry().getValue();
        assertEquals(expectedPrice, bestAsk.pricePerUnit(), 1e-6, "Unexpected bestAsk price");
        assertEquals(expectedTotalVolume, bestAsk.occupancy().totalVolume(), "Unexpected bestAsk totalVolume");

        return bestAsk;
    }

    public static @NotNull PriceLevel<?> assertBestBid(
            @NotNull ProductData productData,
            double expectedPrice,
            long expectedTotalVolume
    ) {
        ImmutableSortedMap<Double, PriceLevel<?>> bids = productData.tradableLevels(PriceType.INSTASELL);
        assertFalse(bids.isEmpty(), () -> "Expected non-empty bid side for " + productData.getProductId());
        PriceLevel<?> bestBid = bids.firstEntry().getValue();
        assertEquals(expectedPrice, bestBid.pricePerUnit(), 1e-6, "Unexpected bestBid price");
        assertEquals(expectedTotalVolume, bestBid.occupancy().totalVolume(), "Unexpected bestBid totalVolume");

        return bestBid;
    }
}
