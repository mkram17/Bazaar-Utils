package com.github.mkram17.bazaarutils.testsupport.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** Keeps real order constructors independent of the live API and resource repository. */
public final class MarketDataFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final String DEFAULT_PRODUCT_ID = "TEST_PRODUCT";
    private static final double DEFAULT_UNIT_PRICE = 10.0;
    private static final long DEFAULT_SNAPSHOT_TIMESTAMP_MS = 1L;

    private final Map<String, ProductInfo> productsByDisplayName = new ConcurrentHashMap<>();
    private final Map<String, ProductInfo> productsById = new ConcurrentHashMap<>();
    private final Map<String, ProductBook> booksById = new ConcurrentHashMap<>();

    private double defaultUnitPrice = DEFAULT_UNIT_PRICE;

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
            MockedStatic<ProductInfo> productMock = Mockito.mockStatic(ProductInfo.class);
            MockedStatic<BazaarDataQuery> queryMock = Mockito.mockStatic(BazaarDataQuery.class);
            this.products = productMock;
            this.queries = queryMock;

            productMock.when(() -> ProductInfo.fromDisplayName(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String displayName) ->
                            Optional.of(productsByDisplayName.getOrDefault(
                                    displayName, stubProduct(DEFAULT_PRODUCT_ID, displayName)))));
            productMock.when(() -> ProductInfo.fromProductId(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String productId) ->
                            Optional.of(productsById.getOrDefault(
                                    productId, stubProduct(productId, "Test Product")))));
            productMock.when(() -> ProductInfo.isValidProductId(Mockito.anyString())).thenReturn(true);
            productMock.when(() -> ProductInfo.isValidDisplayName(Mockito.anyString())).thenReturn(true);

            queryMock.when(() -> BazaarDataQuery.product(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer((String productId) ->
                            Optional.of(booksById.getOrDefault(productId, defaultBook()))));
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull MarketDataFixture registerProduct(@NotNull String productId, @NotNull String displayName) {
        ProductInfo info = stubProduct(productId, displayName);
        productsById.put(productId, info);
        productsByDisplayName.put(displayName, info);
        return this;
    }

    public @NotNull MarketDataFixture setDefaultPrice(double defaultUnitPrice) {
        this.defaultUnitPrice = defaultUnitPrice;
        return this;
    }

    public @NotNull MarketDataFixture registerBook(@NotNull String productId, @NotNull ProductBook book) {
        booksById.put(productId, book);
        return this;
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
        try {
            closeSafely(queries);
            queries = null;
            closeSafely(products);
            products = null;
        } finally {
            productsByDisplayName.clear();
            productsById.clear();
            booksById.clear();
            defaultUnitPrice = DEFAULT_UNIT_PRICE;
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull ProductBook defaultBook() {
        BazaarDataOrigin.ApiSnapshot origin = new BazaarDataOrigin.ApiSnapshot(DEFAULT_SNAPSHOT_TIMESTAMP_MS);
        var level = BookFixtures.level(defaultUnitPrice, 1L, 1, origin);
        ProductData data = BookFixtures.productWithSides(
                DEFAULT_PRODUCT_ID,
                List.of(level),
                List.of(level),
                origin);
        return data.asBook();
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

    private static void closeSafely(@Nullable AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Ensure remaining static mocks tear down cleanly.
        }
    }
}
