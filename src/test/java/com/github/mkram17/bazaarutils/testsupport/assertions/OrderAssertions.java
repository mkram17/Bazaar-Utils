package com.github.mkram17.bazaarutils.testsupport.assertions;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

/** Domain-level JUnit assertions for {@link Order} and {@link OrderRequest} instances. */
public final class OrderAssertions {
    private OrderAssertions() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void assertBuyOrder(
            @NotNull Order order,
            @NotNull String expectedProductId,
            double expectedPricePerItem,
            int expectedOriginalAmount
    ) {
        assertEquals(TransactionType.Side.BUY, order.side(), "Expected BUY order side");
        assertEquals(expectedProductId, order.productId(), "Unexpected productId");
        assertEquals(expectedPricePerItem, order.pricePerItem(), 1e-6, "Unexpected pricePerItem");
        assertEquals(expectedOriginalAmount, order.originalAmount(), "Unexpected originalAmount");
    }

    public static void assertSellOrder(
            @NotNull Order order,
            @NotNull String expectedProductId,
            double expectedPricePerItem,
            int expectedOriginalAmount
    ) {
        assertEquals(TransactionType.Side.SELL, order.side(), "Expected SELL order side");
        assertEquals(expectedProductId, order.productId(), "Unexpected productId");
        assertEquals(expectedPricePerItem, order.pricePerItem(), 1e-6, "Unexpected pricePerItem");
        assertEquals(expectedOriginalAmount, order.originalAmount(), "Unexpected originalAmount");
    }

    public static void assertOrderProgress(
            @NotNull Order order,
            int expectedFilled,
            int expectedClaimed,
            @NotNull Class<? extends OrderStatus> expectedStatusType
    ) {
        assertEquals(expectedFilled, order.filledAmount(), "Unexpected filledAmount");
        assertEquals(expectedClaimed, order.claimedAmount(), "Unexpected claimedAmount");
        assertInstanceOf(expectedStatusType, order.status(), "Unexpected order status");
    }

    public static <R extends OrderRequest<?>> @NotNull R assertSinglePending(
            @NotNull List<OrderRequest<?>> pending,
            @NotNull Class<R> expectedType
    ) {
        assertEquals(1, pending.size(), () -> "Expected 1 pending request, found " + pending);
        return assertInstanceOf(expectedType, pending.getFirst());
    }

    public static @NotNull OrderRequest.Claim assertPendingClaim(
            @NotNull OrderRequest<?> request,
            @NotNull Order expectedTarget,
            @NotNull OptionalInt expectedProjection,
            @NotNull OrderRequest.ClaimDestination expectedDestination,
            @Nullable OrderRequest.ClaimHint expectedHint
    ) {
        OrderRequest.Claim claim = assertInstanceOf(OrderRequest.Claim.class, request);
        assertEquals(expectedTarget.id(), claim.target().id(), "Unexpected claim target order ID");
        assertEquals(expectedProjection, claim.projectedClaim(), "Unexpected projectedClaim");
        assertEquals(expectedDestination, claim.destination(), "Unexpected claim destination");
        assertEquals(expectedHint, claim.rejectionHint(), "Unexpected claim rejectionHint");

        return claim;
    }

    public static @NotNull OrderRequest.Cancel assertPendingCancel(
            @NotNull OrderRequest<?> request,
            @NotNull Order expectedTarget,
            @Nullable OrderRequest.CancelHint expectedHint
    ) {
        OrderRequest.Cancel cancel = assertInstanceOf(OrderRequest.Cancel.class, request);
        assertEquals(expectedTarget.id(), cancel.target().id(), "Unexpected cancel target order ID");
        assertEquals(expectedHint, cancel.rejectionHint(), "Unexpected cancel rejectionHint");
        assertEquals(expectedHint != null, cancel.expectsRejection(), "Unexpected expectsRejection flag");

        return cancel;
    }
}
