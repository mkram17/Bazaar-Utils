package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Screen snapshot codecs")
class ScreenSnapshotCodecsTest {
    @Test
    @DisplayName("round-trips OrdersScreenSnapshot with integer map keys and @DefaultEmpty offScreenOrders")
    void roundTripsOrdersScreenSnapshotWithIntegerMapKeysAndDefaultEmpty() {
        Order order = OrderFixtures.sell("DIAMOND")
                .id(UUID.fromString("123e4567-e89b-12d3-a456-426614174001"))
                .unknownPrice()
                .amount(32)
                .progress(OrderProgress.EMPTY)
                .slot(new OrderSlotPosition.OffScreen(2))
                .status(OrderStatus.Set.INSTANCE)
                .placedAt(10L)
                .lastUpdatedAt(20L)
                .build();
        OrdersScreenSnapshot snapshot = new OrdersScreenSnapshot(
                "orders-1", "Orders", 500L, null, Map.of(10, order), List.of(), List.of(
                        new OrdersScreenSnapshot.ParsedEntry(
                                10,
                                new OrderInfo("Diamond", "DIAMOND", TransactionType.Side.SELL, new PriceInfo.Exact(8.0), 32),
                                UnitCount.exact(0),
                                UnitCount.exact(0),
                                OrderAttribution.Self.INSTANCE,
                                OrderStatus.Set.INSTANCE,
                                null,
                                0,
                                false)),
                List.of(new OrdersScreenSnapshot.PendingRequest("req-1", "Place", 10L, "DIAMOND", "desc"))
        );

        JsonObject encoded = OrdersScreenSnapshotCodec.CODEC.encodeStart(JsonOps.INSTANCE, snapshot).getOrThrow().getAsJsonObject();
        assertTrue(encoded.getAsJsonObject("bySlot").has("10"));
        encoded.remove("offScreenOrders");
        assertEquals(snapshot, OrdersScreenSnapshotCodec.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
    }

    @Test
    @DisplayName("round-trips nullable fields on SellableScreenSnapshot")
    void roundTripsNullableFieldsOnSellableScreenSnapshot() {
        SellableScreenSnapshot withNulls = new SellableScreenSnapshot(
                "screen-1", null, "Bazaar", 42L, null, null, null, List.of());
        JsonElement json = SellableScreenSnapshotCodec.CODEC.encodeStart(JsonOps.INSTANCE, withNulls).getOrThrow();
        SellableScreenSnapshot decoded = SellableScreenSnapshotCodec.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertNull(decoded.screenType());
        assertNull(decoded.instantSell());
        assertNull(decoded.sellSacks());
        assertNull(decoded.observedTax());
        assertEquals(withNulls, decoded);
    }

    @Test
    @DisplayName("round-trips populated OrdersScreenSnapshot with profileName and offScreenOrders")
    void roundTripsPopulatedOrdersScreenSnapshot() {
        Order visibleOrder = OrderFixtures.buyOrder("MITHRIL", 12.5, 64, 100L);
        Order offScreenOrder = OrderFixtures.sell("DIAMOND")
                .id(UUID.fromString("123e4567-e89b-12d3-a456-426614174002"))
                .price(8.0)
                .amount(32)
                .progress(OrderProgress.exact(16, 8))
                .slot(new OrderSlotPosition.OffScreen(28))
                .status(new OrderStatus.Partial(100L, 200L))
                .placedAt(100L)
                .lastUpdatedAt(200L)
                .build();
        OrdersScreenSnapshot populated = new OrdersScreenSnapshot(
                "orders-2",
                "Orders",
                750L,
                "Mango",
                Map.of(10, visibleOrder),
                List.of(offScreenOrder),
                List.of(new OrdersScreenSnapshot.ParsedEntry(
                        10,
                        new OrderInfo("Mithril", "MITHRIL", TransactionType.Side.BUY, new PriceInfo.Exact(12.5), 64),
                        UnitCount.exact(0),
                        UnitCount.exact(0),
                        OrderAttribution.SelfInCoop.INSTANCE,
                        OrderStatus.Set.INSTANCE,
                        9_999L,
                        2,
                        true)),
                List.of(new OrdersScreenSnapshot.PendingRequest("req-2", "Claim", 700L, "MITHRIL", "claim 64"))
        );

        JsonElement json = OrdersScreenSnapshotCodec.CODEC.encodeStart(JsonOps.INSTANCE, populated).getOrThrow();
        assertEquals(populated, OrdersScreenSnapshotCodec.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
    }

    @Test
    @DisplayName("round-trips populated SellableScreenSnapshot with items, tax, and targets")
    void roundTripsPopulatedSellableScreenSnapshot() {
        OrderInfo info = new OrderInfo("Diamond", "DIAMOND", TransactionType.Side.SELL, new PriceInfo.Exact(8.5), 64);
        SellableItemList instantSell = new SellableItemList(
                List.of(info),
                Optional.of(new SellableItemList.OtherItems(128, 1_024.0)));
        SellableItemList sellSacks = new SellableItemList(List.of(info), Optional.empty());
        SellableScreenSnapshot populated = new SellableScreenSnapshot(
                "screen-2",
                "PRODUCT_PAGE",
                "Diamond",
                420L,
                instantSell,
                sellSacks,
                TaxRate.ofPercent(1.125),
                List.of(new SellableScreenSnapshot.TargetEntry(11, "DIAMOND", "Diamond", 64, TransactionType.INSTANT_SELL))
        );

        JsonElement json = SellableScreenSnapshotCodec.CODEC.encodeStart(JsonOps.INSTANCE, populated).getOrThrow();
        assertEquals(populated, SellableScreenSnapshotCodec.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
    }
}
