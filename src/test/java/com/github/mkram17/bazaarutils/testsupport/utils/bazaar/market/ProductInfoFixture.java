package com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market;

import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;

import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Isolated per-test stub for {@link ProductInfo} static lookups.
 *
 * <p>Do not combine with {@code MarketDataFixture} on the same test (both mock {@link ProductInfo}
 * statically).
 */
public final class ProductInfoFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final Map<String, ProductInfo> byId = new LinkedHashMap<>();
    private final Map<String, ProductInfo> byLowerName = new LinkedHashMap<>();
    private final Map<ItemStack, ProductInfo> byStack = new IdentityHashMap<>();

    private @Nullable MockedStatic<ProductInfo> productInfoMock;
    private boolean delegateStacksToDisplayName;
    private boolean defaultAnyProductId;
    private boolean defaultAnyDisplayName;
    private int stackLookupCount;

    public ProductInfoFixture() {
        this(true);
    }

    private ProductInfoFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull ProductInfoFixture extension() {
        return new ProductInfoFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (productInfoMock != null) return;

        MockedStatic<ProductInfo> mock = Mockito.mockStatic(
                ProductInfo.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.productInfoMock = mock;
        try {
            mock.when(() -> ProductInfo.fromProductId(Mockito.nullable(String.class)))
                    .thenAnswer(invocation -> lookupById(invocation.getArgument(0, String.class)));
            mock.when(() -> ProductInfo.fromDisplayName(Mockito.nullable(String.class)))
                    .thenAnswer(invocation -> lookupByDisplayName(invocation.getArgument(0, String.class)));
            mock.when(() -> ProductInfo.fromItemStack(Mockito.nullable(ItemStack.class)))
                    .thenAnswer(invocation -> lookupByStack(invocation.getArgument(0, ItemStack.class)));
            mock.when(() -> ProductInfo.isValidProductId(Mockito.nullable(String.class)))
                    .thenAnswer(invocation -> lookupById(invocation.getArgument(0, String.class)).isPresent());
            mock.when(() -> ProductInfo.isValidDisplayName(Mockito.nullable(String.class)))
                    .thenAnswer(invocation -> lookupByDisplayName(invocation.getArgument(0, String.class)).isPresent());
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull ProductInfoFixture register(@NotNull String productId, @NotNull String displayName) {
        ProductInfo info = simple(productId, displayName);
        byId.put(productId, info);
        byLowerName.put(displayName.toLowerCase(Locale.ROOT), info);

        return this;
    }

    public @NotNull ProductInfoFixture registerStack(
            @NotNull ItemStack stack,
            @NotNull String productId,
            @NotNull String displayName
    ) {
        ProductInfo info = simple(productId, displayName);
        byStack.put(stack, info);

        return this;
    }

    public @NotNull ProductInfoFixture delegateItemStackToDisplayName() {
        this.delegateStacksToDisplayName = true;
        return this;
    }

    public @NotNull ProductInfoFixture defaultAnyProductId(boolean enabled) {
        this.defaultAnyProductId = enabled;
        return this;
    }

    public @NotNull ProductInfoFixture defaultAnyDisplayName(boolean enabled) {
        this.defaultAnyDisplayName = enabled;
        return this;
    }

    public int stackLookupCount() {
        return stackLookupCount;
    }

    public @NotNull ProductInfoFixture resetStackLookupCount() {
        this.stackLookupCount = 0;
        return this;
    }

    public @NotNull ProductInfoFixture clear() {
        byId.clear();
        byLowerName.clear();
        byStack.clear();
        stackLookupCount = 0;

        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        clear();
        delegateStacksToDisplayName = false;
        defaultAnyProductId = false;
        defaultAnyDisplayName = false;
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<ProductInfo> active = productInfoMock;
        productInfoMock = null;
        clear();
        delegateStacksToDisplayName = false;
        defaultAnyProductId = false;
        defaultAnyDisplayName = false;
        FixtureCleanup.closeSafely(active);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull Optional<ProductInfo> lookupById(@Nullable String productId) {
        if (productId == null) return Optional.empty();
        ProductInfo hit = byId.get(productId);
        if (hit != null) return Optional.of(hit);
        return defaultAnyProductId ? Optional.of(simple(productId, productId)) : Optional.empty();
    }

    private @NotNull Optional<ProductInfo> lookupByDisplayName(@Nullable String name) {
        if (name == null) return Optional.empty();
        ProductInfo hit = byLowerName.get(name.toLowerCase(Locale.ROOT));
        if (hit != null) return Optional.of(hit);
        return defaultAnyDisplayName ? Optional.of(simple(name, name)) : Optional.empty();
    }

    private @NotNull Optional<ProductInfo> lookupByStack(@Nullable ItemStack stack) {
        stackLookupCount++;
        if (stack == null || stack.isEmpty()) return Optional.empty();

        ProductInfo hit = byStack.get(stack);
        if (hit != null) return Optional.of(hit);
        if (!delegateStacksToDisplayName) return Optional.empty();

        return lookupByDisplayName(stack.getHoverName().getString());
    }

    private static @NotNull ProductInfo simple(@NotNull String productId, @NotNull String displayName) {
        return new ProductInfo() {
            @Override
            public @NotNull String getProductId() {
                return productId;
            }

            @Override
            public @NotNull String getName() {
                return displayName;
            }
        };
    }
}
