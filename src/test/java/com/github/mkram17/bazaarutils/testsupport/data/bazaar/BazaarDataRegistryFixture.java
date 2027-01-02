package com.github.mkram17.bazaarutils.testsupport.data.bazaar;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.AdditionalAnswers;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Scoped per-test isolation for {@link BazaarDataRegistry} backed by an isolated
 * {@link ConcurrentHashMap} so tests never share static product book state.
 */
public final class BazaarDataRegistryFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final ConcurrentHashMap<String, ProductData> registry = new ConcurrentHashMap<>();
    private final GenerationKeyed.Counter marketGeneration = GenerationKeyed.counter();

    private @Nullable MockedStatic<BazaarDataRegistry> registryMock;

    public BazaarDataRegistryFixture() {
        this(true);
    }

    private BazaarDataRegistryFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull BazaarDataRegistryFixture extension() {
        return new BazaarDataRegistryFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (registryMock != null) return;

        MockedStatic<BazaarDataRegistry> mock = Mockito.mockStatic(
                BazaarDataRegistry.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.registryMock = mock;
        try {
            mock.when(() -> BazaarDataRegistry.getOrCreate(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer(this::getOrCreateProduct));
            mock.when(() -> BazaarDataRegistry.get(Mockito.anyString()))
                    .thenAnswer(AdditionalAnswers.answer(this::getProduct));
            mock.when(BazaarDataRegistry::productIds)
                    .thenAnswer(invocation -> productIds());
            mock.when(BazaarDataRegistry::generation)
                    .thenAnswer(invocation -> Generation.of(marketGeneration));
            mock.when(BazaarDataRegistry::bumpGeneration)
                    .thenAnswer(invocation -> {
                        marketGeneration.bump();
                        return null;
                    });
        } catch (Throwable failure) {
            this.registryMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull ProductData getOrCreate(@NotNull String productId) {
        return getOrCreateProduct(productId);
    }

    public @Nullable ProductData productData(@NotNull String productId) {
        return getProduct(productId);
    }

    public void clear() {
        registry.clear();
        marketGeneration.bump();
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        clear();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<BazaarDataRegistry> mock = registryMock;
        registryMock = null;
        try {
            FixtureCleanup.closeSafely(mock);
        } finally {
            PriceLevel.OWNERSHIP_BASIS.reset();
            PriceLevel.EQUALITY_BASIS.reset();
            registry.clear();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull Set<String> productIds() {
        return Collections.unmodifiableSet(registry.keySet());
    }

    private @NotNull ProductData getOrCreateProduct(@NotNull String productId) {
        return registry.computeIfAbsent(productId, ProductData::new);
    }

    private @Nullable ProductData getProduct(@NotNull String productId) {
        return registry.get(productId);
    }
}
