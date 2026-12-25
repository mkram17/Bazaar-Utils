package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.config.patcher.Patch;
import com.github.mkram17.bazaarutils.config.patcher.ops.AddListPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.AddPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.CompoundPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.MovePatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.RemovePatch;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPICodec;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.data.SellableAPICodec;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorageCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgradesCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScaleCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceTypeCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionTypeCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttributionCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgressCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPositionCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatusCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfoCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRateCodec;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BazaarUtilsCodecsTest {
    @Test
    void roundTripsOrderAndNestedDispatchHierarchiesWithExactWireKeys() {
        Order expiredOrder = new Order(
                UUID.fromString("123e4567-e89b-12d3-a456-426614174000"),
                "ENCHANTED_DIAMOND",
                TransactionType.Side.BUY,
                new PriceInfo.Exact(1234.5),
                64,
                OrderProgress.exact(64, 32),
                new OrderSlotPosition.OnScreen(10),
                new OrderStatus.Expired(999L, new OrderStatus.Filled(500L)),
                100L,
                999L,
                OrderAttribution.CoopPeer.of("PeerName"),
                Optional.of(7777L)
        );

        JsonObject encoded = Order.CODEC.encodeStart(JsonOps.INSTANCE, expiredOrder).getOrThrow().getAsJsonObject();
        assertEquals("exact", encoded.getAsJsonObject("price").get("type").getAsString());
        assertEquals(1234.5, encoded.getAsJsonObject("price").get("price").getAsDouble());
        assertEquals("on_screen", encoded.getAsJsonObject("slotPosition").get("type").getAsString());
        assertEquals("expired", encoded.getAsJsonObject("status").get("type").getAsString());
        assertEquals("filled", encoded.getAsJsonObject("status").getAsJsonObject("interrupted").get("type").getAsString());
        assertEquals("coop_peer", encoded.getAsJsonObject("attribution").get("type").getAsString());
        assertEquals(7777L, encoded.get("expiresAt").getAsLong());

        Order decoded = Order.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(expiredOrder, decoded);
    }

    @Test
    void restoresStrictImpliedInvariantWhileSupportingLegacyDecodeViaCodecCreator() {
        // Strict constructor rejects NaN — no magic sentinel left in domain code.
        assertThrows(IllegalArgumentException.class, () -> new PriceInfo.Implied(100.0, 10, Double.NaN, 100.0));

        // Legacy JSON missing minPrice/maxPrice decodes via @CodecCreator symmetric fallback.
        JsonObject impliedJson = new JsonObject();
        impliedJson.addProperty("type", "implied");
        impliedJson.addProperty("price", 100.0);
        impliedJson.addProperty("volume", 10);
        PriceInfo.Implied decodedImplied =
                assertInstanceOf(PriceInfo.Implied.class, PriceInfoCodec.CODEC.parse(JsonOps.INSTANCE, impliedJson).getOrThrow());
        assertEquals(100.0, decodedImplied.pricePerItem());
        assertEquals(10, decodedImplied.volume());
        assertEquals(100.0, decodedImplied.minPrice());
        assertEquals(100.0, decodedImplied.maxPrice());

        // Explicit minPrice/maxPrice round-trip intact.
        PriceInfo explicit = new PriceInfo.Implied(100.0, 10, 99.5, 100.5);
        JsonObject encoded = PriceInfoCodec.CODEC.encodeStart(JsonOps.INSTANCE, explicit).getOrThrow().getAsJsonObject();
        assertEquals("implied", encoded.get("type").getAsString());
        assertEquals(99.5, encoded.get("minPrice").getAsDouble());
        assertEquals(100.5, encoded.get("maxPrice").getAsDouble());
        assertEquals(explicit, PriceInfoCodec.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
    }

    @Test
    void preservesUnitAndDefaultAnnotationsAcrossDispatchAndOrderProgress() {
        assertEquals(PriceInfo.Unknown.INSTANCE, roundTrip(PriceInfoCodec.CODEC, PriceInfo.Unknown.INSTANCE));
        assertEquals(OrderAttribution.Self.INSTANCE, roundTrip(OrderAttributionCodec.CODEC, OrderAttribution.Self.INSTANCE));
        assertEquals(OrderAttribution.SelfInCoop.INSTANCE, roundTrip(OrderAttributionCodec.CODEC, OrderAttribution.SelfInCoop.INSTANCE));
        assertEquals(OrderSlotPosition.Terminal.INSTANCE, roundTrip(OrderSlotPositionCodec.CODEC, OrderSlotPosition.Terminal.INSTANCE));
        assertEquals(OrderSlotPosition.Unknown.INSTANCE, roundTrip(OrderSlotPositionCodec.CODEC, OrderSlotPosition.Unknown.INSTANCE));
        assertEquals(OrderStatus.Set.INSTANCE, roundTrip(OrderStatusCodec.CODEC, OrderStatus.Set.INSTANCE));

        JsonObject progressJson = new JsonObject();
        progressJson.add("filled", UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, UnitCount.exact(10)).getOrThrow());
        progressJson.add("claimed", UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, UnitCount.exact(5)).getOrThrow());
        OrderProgress decodedProgress = OrderProgressCodec.CODEC.parse(JsonOps.INSTANCE, progressJson).getOrThrow();
        assertEquals(0, decodedProgress.predictedFill());
    }

    @Test
    void roundTripsNullableFieldsOnSellableSnapshot() {
        SellableAPI.SellableSnapshot withNulls = new SellableAPI.SellableSnapshot(
                "screen-1", null, "Bazaar", 42L, null, null, null, List.of());
        JsonElement json = SellableAPICodec.SellableSnapshot.CODEC.encodeStart(JsonOps.INSTANCE, withNulls).getOrThrow();
        SellableAPI.SellableSnapshot decoded = SellableAPICodec.SellableSnapshot.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertNull(decoded.screenType());
        assertNull(decoded.instantSell());
        assertNull(decoded.sellSacks());
        assertNull(decoded.observedTax());
        assertEquals(withNulls, decoded);
    }

    @Test
    void roundTripsOrdersSnapshotWithIntegerMapKeysAndDefaultEmpty() {
        Order order = new Order(
                UUID.fromString("123e4567-e89b-12d3-a456-426614174001"),
                "DIAMOND",
                TransactionType.Side.SELL,
                PriceInfo.Unknown.INSTANCE,
                32,
                OrderProgress.EMPTY,
                new OrderSlotPosition.OffScreen(2),
                OrderStatus.Set.INSTANCE,
                10L,
                20L,
                OrderAttribution.Self.INSTANCE,
                Optional.empty()
        );
        RenderedOrdersAPI.OrdersSnapshot snapshot = new RenderedOrdersAPI.OrdersSnapshot(
                "orders-1", "Orders", 500L, null, Map.of(10, order), List.of(), List.of(
                        new RenderedOrdersAPI.ParsedEntrySnapshot(
                                10,
                                new OrderInfo("Diamond", "DIAMOND", TransactionType.Side.SELL, new PriceInfo.Exact(8.0), 32),
                                UnitCount.exact(0),
                                UnitCount.exact(0),
                                OrderAttribution.Self.INSTANCE,
                                OrderStatus.Set.INSTANCE,
                                null,
                                0,
                                false)),
                List.of(new RenderedOrdersAPI.RequestSnapshot("req-1", "Place", 10L, "DIAMOND", "desc"))
        );

        JsonObject encoded = RenderedOrdersAPICodec.OrdersSnapshot.CODEC.encodeStart(JsonOps.INSTANCE, snapshot).getOrThrow().getAsJsonObject();
        assertTrue(encoded.getAsJsonObject("bySlot").has("10"));
        encoded.remove("offScreenOrders");
        RenderedOrdersAPI.OrdersSnapshot decoded = RenderedOrdersAPICodec.OrdersSnapshot.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
        assertEquals(snapshot, decoded);
    }

    @Test
    void defaultsProfileFlagsEnumWhenAbsent() {
        JsonObject json = new JsonObject();
        json.addProperty("isCoop", true);
        ProfileFlagsStorage.Data decoded = ProfileFlagsStorageCodec.Data.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertTrue(decoded.isCoop());
        assertEquals(PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED, decoded.bazaarFlipperTier());
    }

    @Test
    void roundTripsCompoundConfigPatchHierarchy() {
        Patch compound = new CompoundPatch(List.of(
                new MovePatch("a.b", "c.d"),
                new RemovePatch("old.key"),
                new AddPatch("list", new JsonPrimitive("item")),
                new AddListPatch("items", List.of(new JsonPrimitive(1), new JsonPrimitive(2)))
        ));

        JsonElement json = ConfigPatches.CODEC.encodeStart(JsonOps.INSTANCE, compound).getOrThrow();
        JsonObject encodedObj = json.getAsJsonObject();
        assertEquals("bazaarutils:compound", encodedObj.get("type").getAsString());
        assertEquals("bazaarutils:move", encodedObj.getAsJsonArray("patches").get(0).getAsJsonObject().get("type").getAsString());
        Patch decoded = ConfigPatches.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertEquals(compound, decoded);
        assertEquals(decoded, Patch.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow());
    }

    @Test
    void roundTripsInlineTaxRateUnitCountAndGeneratedEnums() {
        JsonElement taxJson = TaxRateCodec.CODEC.encodeStart(JsonOps.INSTANCE, TaxRate.ofPercent(1.25)).getOrThrow();
        assertEquals(1.25, taxJson.getAsDouble());
        assertEquals(TaxRate.ofPercent(1.25), TaxRateCodec.CODEC.parse(JsonOps.INSTANCE, taxJson).getOrThrow());

        JsonElement exactJson = UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, UnitCount.exact(64)).getOrThrow();
        assertEquals(64, exactJson.getAsInt());
        assertEquals(UnitCount.exact(64), UnitCount.CODEC.parse(JsonOps.INSTANCE, exactJson).getOrThrow());

        UnitCount bounded = UnitCount.of(100, 95, 105);
        JsonElement boundedJson = UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, bounded).getOrThrow();
        assertTrue(boundedJson.isJsonObject());
        assertEquals(bounded, UnitCount.CODEC.parse(JsonOps.INSTANCE, boundedJson).getOrThrow());

        assertEquals(PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER,
                roundTrip(PlayerAccountUpgradesCodec.BazaarFlipper.CODEC, PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER));
        assertEquals(AbbreviationScale.MILLION,
                roundTrip(AbbreviationScaleCodec.CODEC, AbbreviationScale.MILLION));
        assertEquals(PriceType.INSTASELL,
                roundTrip(PriceTypeCodec.CODEC, PriceType.INSTASELL));
        assertEquals(TransactionType.Side.SELL,
                roundTrip(TransactionTypeCodec.Side.CODEC, TransactionType.Side.SELL));
    }

    @Test
    void returnsDataResultErrorForMalformedZonedDateTime() {
        var result = CodecUtils.ZONED_DATE_TIME.parse(JsonOps.INSTANCE, new JsonPrimitive("not-a-timestamp"));
        assertTrue(result.isError());
    }

    @Test
    void returnsDataResultErrorForMalformedNumericMapKeys() {
        assertTrue(CodecUtils.INT_KEY.parse(JsonOps.INSTANCE, new JsonPrimitive("abc")).isError());
        assertTrue(CodecUtils.LONG_KEY.parse(JsonOps.INSTANCE, new JsonPrimitive("not-a-long")).isError());
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static <T> T roundTrip(Codec<T> codec, T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();

        return codec.parse(JsonOps.INSTANCE, encoded).getOrThrow();
    }
}
