package com.github.mkram17.bazaarutils.testsupport.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;

/** Keeps real order constructors independent of the live API and resource repository. */
public final class MarketDataFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final String DEFAULT_PRODUCT_ID = "TEST_PRODUCT";
    private static final double DEFAULT_UNIT_PRICE = 10.0;
    private static final long DEFAULT_SNAPSHOT_TIMESTAMP_MS = 1L;

    private @Nullable MockedStatic<ProductInfo> products;
    private @Nullable MockedStatic<BazaarDataQuery> queries;

    public MarketDataFixture() {
        this(true);
    }

    private MarketDataFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull MarketDataFixture extension() {
        return new MarketDataFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (products != null) return;
        try {
            MockedStatic<ProductInfo> productMock = Mockito.mockStatic(
                    ProductInfo.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            this.products = productMock;

            MockedStatic<BazaarDataQuery> queryMock = Mockito.mockStatic(
                    BazaarDataQuery.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            this.queries = queryMock;

            productMock.when(() -> ProductInfo.fromDisplayName(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String displayName) ->
                            Optional.of(stubProduct(DEFAULT_PRODUCT_ID, displayName))));
            productMock.when(() -> ProductInfo.fromProductId(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String productId) ->
                            Optional.of(stubProduct(productId, "Test Product"))));
            productMock.when(() -> ProductInfo.isValidProductId(Mockito.anyString())).thenReturn(true);
            productMock.when(() -> ProductInfo.isValidDisplayName(Mockito.anyString())).thenReturn(true);

            queryMock.when(() -> BazaarDataQuery.product(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String productId) ->
                            Optional.of(defaultBook())));
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<BazaarDataQuery> activeQueries = queries;
        MockedStatic<ProductInfo> activeProducts = products;
        queries = null;
        products = null;
        FixtureCleanup.closeSafely(activeQueries, activeProducts);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static @NotNull ProductBook defaultBook() {
        BazaarDataOrigin.ApiSnapshot origin = new BazaarDataOrigin.ApiSnapshot(DEFAULT_SNAPSHOT_TIMESTAMP_MS);
        var level = BookFixtures.level(DEFAULT_UNIT_PRICE, 1L, 1, origin);
        ProductData data = BookFixtures.productWithSides(
                DEFAULT_PRODUCT_ID,
                List.of(level),
                List.of(level),
                origin);

        return data.getBookView();
    }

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
