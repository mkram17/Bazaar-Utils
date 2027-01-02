package com.github.mkram17.bazaarutils.testsupport.data;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.Optional;

/**
 * Single-responsibility fixture isolating static {@link HandledOrderAPI} lookups so order-capture
 * tests can stub the currently focused Options-menu order declaratively.
 */
public final class HandledOrderApiFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private @Nullable Order focusedOrder;

    private @Nullable MockedStatic<HandledOrderAPI> apiMock;

    public HandledOrderApiFixture() {
        this(true);
    }

    private HandledOrderApiFixture(boolean startImmediately) {
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull HandledOrderApiFixture extension() {
        return new HandledOrderApiFixture(false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (apiMock != null) return;

        focusedOrder = null;
        MockedStatic<HandledOrderAPI> mock = Mockito.mockStatic(
                HandledOrderAPI.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.apiMock = mock;
        try {
            mock.when(HandledOrderAPI::get).thenAnswer(invocation -> Optional.ofNullable(focusedOrder));
            mock.when(HandledOrderAPI::getAsInfo).thenAnswer(invocation -> Optional.ofNullable(focusedOrder).flatMap(OrderInfo::of));
        } catch (Throwable failure) {
            this.apiMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull HandledOrderApiFixture setOrder(@Nullable Order order) {
        this.focusedOrder = order;
        return this;
    }

    public @NotNull HandledOrderApiFixture clearOrder() {
        this.focusedOrder = null;
        return this;
    }

    public @NotNull MockedStatic<HandledOrderAPI> mock() {
        if (apiMock == null) {
            throw new IllegalStateException("HandledOrderApiFixture is not started");
        }

        return apiMock;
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
        MockedStatic<HandledOrderAPI> activeMock = apiMock;
        apiMock = null;
        focusedOrder = null;
        FixtureCleanup.closeSafely(activeMock);
    }
}
