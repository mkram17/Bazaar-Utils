package com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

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
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Isolated {@link OrderRequestBuffer} outbox wired into {@link OrderRequestAPI}.
 *
 * <p>When paired with an {@link InMemoryOrderStore}, enforces the same actionable-target guard
 * as production {@link OrderRequestAPI#submit(ProfileKey, OrderRequest)}.
 */
public final class OrderRequestBufferFixture implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private final LongSupplier clock;
    private final @Nullable InMemoryOrderStore orderStore;

    private OrderRequestBuffer buffer;

    private @Nullable MockedStatic<OrderRequestAPI> orderRequestApiMock;

    public OrderRequestBufferFixture(@NotNull LongSupplier clock, @Nullable InMemoryOrderStore orderStore) {
        this(clock, orderStore, true);
    }

    private OrderRequestBufferFixture(
            @NotNull LongSupplier clock,
            @Nullable InMemoryOrderStore orderStore,
            boolean startImmediately
    ) {
        this.clock = clock;
        this.orderStore = orderStore;
        this.buffer = new OrderRequestBuffer(clock);
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull OrderRequestBufferFixture extension(
            @NotNull LongSupplier clock,
            @Nullable InMemoryOrderStore orderStore
    ) {
        return new OrderRequestBufferFixture(clock, orderStore, false);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public void start() {
        if (orderRequestApiMock != null) return;

        this.buffer = new OrderRequestBuffer(clock);
        OrderRequestBuffer activeBuffer = this.buffer;
        MockedStatic<OrderRequestAPI> mock = Mockito.mockStatic(
                OrderRequestAPI.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.orderRequestApiMock = mock;
        try {
            mock.when(() -> OrderRequestAPI.submit(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::submitToOutbox));
            mock.when(() -> OrderRequestAPI.pending(Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(activeBuffer::pending));
            mock.when(() -> OrderRequestAPI.resolve(
                            Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(this::resolveRequest));
            mock.when(() -> OrderRequestAPI.reconcile(
                            Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answerVoid(activeBuffer::reconcile));
            mock.when(() -> OrderRequestAPI.reconcileAll(
                            Mockito.any(), Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answerVoid(activeBuffer::reconcileAll));
            mock.when(() -> OrderRequestAPI.discard(Mockito.any(), Mockito.any()))
                    .thenAnswer(AdditionalAnswers.answer(activeBuffer::discard));
            mock.when(() -> OrderRequestAPI.abort(Mockito.any(), Mockito.nullable(String.class)))
                    .thenAnswer(AdditionalAnswers.answer(this::abortAny));
            mock.when(() -> OrderRequestAPI.abort(
                            Mockito.any(), Mockito.<Predicate<OrderRequest<?>>>any(), Mockito.nullable(String.class)))
                    .thenAnswer(AdditionalAnswers.answer(this::abortMatching));
            mock.when(() -> OrderRequestAPI.abort(
                            Mockito.any(), Mockito.<Class<OrderRequest<?>>>any(), Mockito.nullable(String.class)))
                    .thenAnswer(AdditionalAnswers.answer(this::abortByType));
        } catch (Throwable failure) {
            this.orderRequestApiMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        return OrderRequestAPI.submit(key, request);
    }

    public @NotNull List<OrderRequest<?>> pending(@NotNull ProfileKey key) {
        return buffer.pending(key);
    }

    public @NotNull OrderRequestBuffer buffer() {
        return buffer;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        this.buffer = new OrderRequestBuffer(clock);
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<OrderRequestAPI> mock = orderRequestApiMock;
        orderRequestApiMock = null;
        FixtureCleanup.closeSafely(mock);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private boolean submitToOutbox(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        if (orderStore != null
                && request instanceof OrderRequest.Targeted<?> targeted
                && Order.findById(orderStore.orders(key), targeted.target().id())
                        .filter(Order::isActionable)
                        .isEmpty()) {
            return false;
        }

        return buffer.submit(key, request);
    }

    private @NotNull OrderRequestBuffer.Lookup<OrderRequest<?>> resolveRequest(
            @NotNull ProfileKey key,
            @NotNull Class<OrderRequest<?>> type,
            @NotNull Predicate<OrderRequest<?>> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource
    ) {
        return buffer.resolve(key, type, match, caller, callerSource);
    }

    private @NotNull Optional<OrderRequest<?>> abortAny(@NotNull ProfileKey key, @Nullable String reason) {
        return buffer.abort(key, reason);
    }

    private @NotNull Optional<OrderRequest<?>> abortMatching(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason
    ) {
        return buffer.abort(key, match, reason);
    }

    private @NotNull Optional<OrderRequest<?>> abortByType(
            @NotNull ProfileKey key,
            @NotNull Class<OrderRequest<?>> type,
            @Nullable String reason
    ) {
        return buffer.abort(key, type, reason);
    }
}
