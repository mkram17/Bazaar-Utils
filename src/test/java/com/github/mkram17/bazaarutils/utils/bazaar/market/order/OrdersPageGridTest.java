package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("OrdersPageGrid")
class OrdersPageGridTest {

    @Test
    @DisplayName("indexVisible keeps visible actionable orders, skips off-screen and terminal, and records collisions")
    void indexVisibleFiltersAndRecordsCollisions() {
        Order visibleFirst = OrderFixtures.buy("MITHRIL")
                .price(10.0)
                .amount(64)
                .slot(10)
                .placedAt(1_000L)
                .build();
        Order visibleCollision = OrderFixtures.sell("COAL")
                .price(5.0)
                .amount(32)
                .slot(10)
                .placedAt(1_500L)
                .build();
        Order offScreen = OrderFixtures.buy("DIAMOND")
                .price(8.0)
                .amount(16)
                .slot(new OrderSlotPosition.OffScreen(28))
                .placedAt(2_000L)
                .build();
        Order terminal = OrderFixtures.buy("GOLD_INGOT")
                .price(4.0)
                .amount(16)
                .slot(OrderSlotPosition.Terminal.INSTANCE)
                .status(new OrderStatus.Claimed(3_000L))
                .placedAt(2_500L)
                .build();
        Order unknownSlot = OrderFixtures.buy("IRON_INGOT")
                .price(3.0)
                .amount(16)
                .slot(OrderSlotPosition.Unknown.INSTANCE)
                .placedAt(2_800L)
                .build();

        OrdersPageGrid.SlotIndex index = OrdersPageGrid.indexVisible(
                List.of(visibleFirst, visibleCollision, offScreen, terminal, unknownSlot));

        assertEquals(1, index.bySlot().size());
        assertEquals(visibleCollision.id(), index.bySlot().get(10).id());
        assertNull(index.bySlot().get(11));

        assertEquals(1, index.collisions().size());
        OrdersPageGrid.SlotCollision collision = index.collisions().getFirst();
        assertEquals(10, collision.slot());
        assertEquals(visibleFirst.id(), collision.existing().id());
        assertEquals(visibleCollision.id(), collision.replacement().id());
    }

    @Test
    @DisplayName("indexVisible returns empty map and no collisions when no orders are visible and actionable")
    void indexVisibleEmptyWhenNoVisibleActionableOrders() {
        Order offScreen = OrderFixtures.buy("DIAMOND")
                .price(8.0)
                .amount(16)
                .slot(new OrderSlotPosition.OffScreen(28))
                .placedAt(1_000L)
                .build();

        OrdersPageGrid.SlotIndex index = OrdersPageGrid.indexVisible(List.of(offScreen));

        assertTrue(index.bySlot().isEmpty());
        assertTrue(index.collisions().isEmpty());
    }
}
