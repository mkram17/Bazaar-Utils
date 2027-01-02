package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OrderSettlement — pure helpers and multi-profile open projection")
class OrderSettlementPureTest {
    private static final double PRICE = 100.0;
    private static final double OTHER_PRICE = 100.5;

    @Test
    @DisplayName("staysOnSameLevel and isSettlingTruncation classify order transitions")
    void staysOnSameLevelAndIsSettlingTruncationClassifyTransitions() {
        var truncBuy = truncatedOrder("P_HELP", TransactionType.Side.BUY, PRICE, 1_000L);
        var stillTrunc = truncBuy.withConfirmedFill(600, new BazaarDataOrigin.OrderFilled(2_000L));
        var exactFill = OrderFixtures.withFill(
                truncBuy,
                UnitCount.exact(1_447),
                new OrderStatus.Partial(1_000L, 2_000L));
        var cancelled = truncBuy.cancelled(new BazaarDataOrigin.OrderCancelled(2_000L));
        var repriced = OrderFixtures.withPrice(truncBuy, PriceInfo.exact(OTHER_PRICE));
        var exactOpen = OrderFixtures.buyOrder("P_HELP", PRICE, 5_000, 1_000L);

        assertTrue(OrderSettlement.staysOnSameLevel(truncBuy, stillTrunc));
        assertFalse(OrderSettlement.staysOnSameLevel(truncBuy, cancelled));
        assertFalse(OrderSettlement.staysOnSameLevel(truncBuy, repriced));

        assertFalse(OrderSettlement.isSettlingTruncation(truncBuy, stillTrunc));
        assertFalse(OrderSettlement.isSettlingTruncation(exactOpen, exactOpen.cancelled(new BazaarDataOrigin.OrderCancelled(2_000L))));
        assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, exactFill));
        assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, cancelled));
        assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, repriced));
    }

    @Test
    @DisplayName("projectOpenAfter updates active profile orders and preserves sibling profiles")
    void projectOpenAfterUpdatesActiveProfileAndPreservesOtherProfiles() {
        ProfileKey active = RequestFixtures.profile("Active");
        ProfileKey other = RequestFixtures.profile("Other");
        ProfileKey fresh = RequestFixtures.profile("Fresh");

        var activeUpdateBefore = OrderFixtures.buyOrder("P_HELP", PRICE, 1_000, 100L);
        var activeUpdateAfter = activeUpdateBefore.withConfirmedFill(200, new BazaarDataOrigin.OrderFilled(500L));
        var activeEvictBefore = OrderFixtures.buyOrder("P_HELP", PRICE, 800, 200L);
        var activeEvictAfter = activeEvictBefore.cancelled(new BazaarDataOrigin.OrderCancelled(500L));
        var activeSwapBuy = OrderFixtures.buy("P_HELP").price(PRICE).amount(300).placedAt(100L).filledAt(400L).build();
        var activeSwapClaimed = activeSwapBuy.withClaim(300, new BazaarDataOrigin.OrderFlipped(500L));
        var activeSwapSell = OrderFixtures.sellOrder("P_HELP", 120.0, 300, 500L);
        var placedNew = OrderFixtures.buyOrder("P_HELP", 90.0, 400, 500L);
        var otherOpen = OrderFixtures.buyOrder("P_HELP", PRICE, 5_000, 100L);

        Map<ProfileKey, List<Order>> allKnown = Map.of(
                active, List.of(activeUpdateBefore, activeEvictBefore, activeSwapBuy),
                other, List.of(otherOpen));
        List<OrderSettlement.ProductBatch<BazaarDataOrigin.UserPositionEvent>> batches = List.of(
                new OrderSettlement.ProductBatch<>("P_HELP", List.of(
                        OrderDelta.Update.fill(activeUpdateBefore, activeUpdateAfter, BookMutation.none()),
                        new OrderDelta.Evict<>(activeEvictBefore, activeEvictAfter, BookMutation.none()),
                        new OrderDelta.Swap<>(activeSwapBuy, activeSwapClaimed, activeSwapSell, BookMutation.none()),
                        new OrderDelta.Place<>(placedNew, BookMutation.none()))));

        var projected = OrderSettlement.projectOpenAfter(allKnown, active, batches);
        assertTrue(projected.contains(activeUpdateAfter));
        assertFalse(projected.contains(activeEvictAfter));
        assertTrue(projected.contains(activeSwapSell));
        assertTrue(projected.contains(placedNew));
        assertTrue(projected.contains(otherOpen));

        // Fresh profile absent from allKnown still receives placed orders
        var freshPlaced = OrderFixtures.buyOrder("P_HELP", 88.0, 250, 500L);
        var freshProjected = OrderSettlement.projectOpenAfter(
                allKnown,
                fresh,
                List.of(new OrderSettlement.ProductBatch<>("P_HELP", List.of(new OrderDelta.Place<>(freshPlaced, BookMutation.none())))));
        assertTrue(freshProjected.contains(freshPlaced));
        assertTrue(freshProjected.contains(otherOpen));
    }

    private static Order truncatedOrder(String productId, TransactionType.Side side, double price, long placedAt) {
        return OrderFixtures.order(productId, side)
                .price(price)
                .amount(10_000)
                .fill(UnitCount.fromItemWire(1_400, "1.4k"))
                .status(new OrderStatus.Partial(placedAt, placedAt + 100L))
                .placedAt(placedAt)
                .lastUpdatedAt(placedAt + 100L)
                .build();
    }
}
