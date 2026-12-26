package com.github.mkram17.bazaarutils.testsupport.data;

import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Per-test static router for {@link SellableAPI.InstantSell} and {@link SellableAPI.SellSacks}
 * so restriction rule tests run without mutating global {@link SellableAPI} state.
 */
public final class SellableApiFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private @Nullable SellableItemList instantSell;
    private @Nullable SellableItemList sellSacks;

    private @Nullable MockedStatic<SellableAPI.InstantSell> instantSellMock;
    private @Nullable MockedStatic<SellableAPI.SellSacks> sellSacksMock;

    public SellableApiFixture() {
        this(true);
    }

    private SellableApiFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull SellableApiFixture extension() {
        return new SellableApiFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (instantSellMock != null) return;
        clearAll();
        try {
            MockedStatic<SellableAPI.InstantSell> instantMock = Mockito.mockStatic(
                    SellableAPI.InstantSell.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            instantMock.when(SellableAPI.InstantSell::hasResult).thenAnswer(invocation -> instantSell != null);
            instantMock.when(SellableAPI.InstantSell::orders)
                    .thenAnswer(invocation -> instantSell != null ? instantSell.items() : List.of());
            instantMock.when(SellableAPI.InstantSell::otherItems)
                    .thenAnswer(invocation -> instantSell != null ? instantSell.otherItems() : Optional.empty());
            this.instantSellMock = instantMock;

            MockedStatic<SellableAPI.SellSacks> sacksMock = Mockito.mockStatic(
                    SellableAPI.SellSacks.class,
                    Mockito.withSettings().strictness(Strictness.LENIENT));
            sacksMock.when(SellableAPI.SellSacks::hasResult).thenAnswer(invocation -> sellSacks != null);
            sacksMock.when(SellableAPI.SellSacks::orders)
                    .thenAnswer(invocation -> sellSacks != null ? sellSacks.items() : List.of());
            sacksMock.when(SellableAPI.SellSacks::otherItems)
                    .thenAnswer(invocation -> sellSacks != null ? sellSacks.otherItems() : Optional.empty());
            this.sellSacksMock = sacksMock;
        } catch (Throwable failure) {
            close();
            throw failure;
        }
    }

    public @NotNull SellableApiFixture instantSell(@NotNull OrderInfo... orders) {
        return instantSell(Arrays.asList(orders), null);
    }

    public @NotNull SellableApiFixture instantSell(
            @NotNull List<OrderInfo> orders,
            @Nullable SellableItemList.OtherItems otherItems
    ) {
        this.instantSell = new SellableItemList(orders, Optional.ofNullable(otherItems));
        return this;
    }

    public @NotNull SellableApiFixture clearInstantSell() {
        this.instantSell = null;
        return this;
    }

    public @NotNull SellableApiFixture sellSacks(@NotNull OrderInfo... orders) {
        return sellSacks(Arrays.asList(orders), null);
    }

    public @NotNull SellableApiFixture sellSacks(
            @NotNull List<OrderInfo> orders,
            @Nullable SellableItemList.OtherItems otherItems
    ) {
        this.sellSacks = new SellableItemList(orders, Optional.ofNullable(otherItems));
        return this;
    }

    public @NotNull SellableApiFixture clearSellSacks() {
        this.sellSacks = null;
        return this;
    }

    public @NotNull SellableApiFixture clearAll() {
        this.instantSell = null;
        this.sellSacks = null;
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
            closeSafely(sellSacksMock);
            sellSacksMock = null;
            closeSafely(instantSellMock);
            instantSellMock = null;
        } finally {
            clearAll();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static void closeSafely(@Nullable AutoCloseable closeable) {
        if (closeable == null) return;
        try {
            closeable.close();
        } catch (Exception ignored) {
            // Ensure remaining static mocks tear down cleanly.
        }
    }
}
