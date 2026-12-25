package com.github.mkram17.bazaarutils.testsupport;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.query.PriceLadder;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.Optional;
import java.util.OptionalDouble;

/** Keeps real order constructors independent of the live API and resource repository. */
public final class MarketDataFixture implements AutoCloseable {
    private final MockedStatic<ProductInfo> products = Mockito.mockStatic(ProductInfo.class);
    private final MockedStatic<BazaarDataQuery> queries = Mockito.mockStatic(BazaarDataQuery.class);

    public MarketDataFixture() {
        products.when(() -> ProductInfo.fromDisplayName(Mockito.anyString()))
                .thenAnswer(invocation -> Optional.of(stubProduct("TEST_PRODUCT", invocation.getArgument(0))));
        products.when(() -> ProductInfo.fromProductId(Mockito.anyString()))
                .thenAnswer(invocation -> Optional.of(stubProduct(invocation.getArgument(0), "Test Product")));
        products.when(() -> ProductInfo.isValidProductId(Mockito.anyString())).thenReturn(true);
        products.when(() -> ProductInfo.isValidDisplayName(Mockito.anyString())).thenReturn(true);

        var level = Mockito.mock(PriceLevel.class);
        Mockito.when(level.orderCount()).thenReturn(1);
        Mockito.when(level.totalVolume()).thenReturn(1L);
        Mockito.when(level.pricePerUnit()).thenReturn(10.0);

        var ladder = Mockito.mock(PriceLadder.class);
        Mockito.when(ladder.bestPrice()).thenReturn(OptionalDouble.of(10.0));
        Mockito.when(ladder.at(Mockito.anyDouble())).thenReturn(Optional.of(level));
        Mockito.when(ladder.best()).thenReturn(Optional.of(level));
        Mockito.when(ladder.standingOf(Mockito.anyDouble())).thenReturn(new PriceLadder.Standing(0, level));

        var book = Mockito.mock(ProductBook.class);
        Mockito.when(book.productId()).thenReturn("TEST_PRODUCT");
        Mockito.when(book.side(Mockito.any(PriceType.class))).thenReturn(ladder);
        Mockito.when(book.side(Mockito.any(TransactionType.class))).thenReturn(ladder);
        Mockito.when(book.asks()).thenReturn(ladder);
        Mockito.when(book.bids()).thenReturn(ladder);

        queries.when(() -> BazaarDataQuery.product(Mockito.anyString())).thenReturn(Optional.of(book));
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void close() {
        queries.close();
        products.close();
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static ProductInfo stubProduct(@NotNull String productId, @NotNull String name) {
        return new ProductInfo() {
            @Override
            public @NotNull String getProductId() {
                return productId;
            }

            @Override
            public @NotNull String getName() {
                return name;
            }
        };
    }
}
