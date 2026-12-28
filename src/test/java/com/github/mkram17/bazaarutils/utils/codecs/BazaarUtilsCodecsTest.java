package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecordCodec;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileFlagsStorageCodec;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.Bookmark;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.BookmarkCodec;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.NumberScale;
import com.github.mkram17.bazaarutils.utils.NumberScaleCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgradesCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemListCodec;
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
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Generated domain and storage codecs")
class BazaarUtilsCodecsTest {
    @BeforeAll
    static void bootstrapRegistries() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Domain dispatch codecs")
    class DomainDispatchCodecs {
        @ParameterizedTest(name = "{0}")
        @MethodSource("allOrderStatuses")
        void roundTripsEveryOrderStatusVariant(OrderStatusCase testCase) {
            JsonObject encoded = OrderStatusCodec.CODEC.encodeStart(JsonOps.INSTANCE, testCase.status())
                    .getOrThrow()
                    .getAsJsonObject();
            assertEquals(testCase.expectedType(), encoded.get("type").getAsString());
            assertEquals(testCase.status(), OrderStatusCodec.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        }

        @Test
        void roundTripsOrderAndNestedDispatchHierarchiesWithExactWireKeys() {
            Order expiredOrder = OrderFixtures.buy("ENCHANTED_DIAMOND")
                    .id(UUID.fromString("123e4567-e89b-12d3-a456-426614174000"))
                    .price(1234.5)
                    .amount(64)
                    .progress(OrderProgress.exact(64, 32))
                    .slot(10)
                    .status(new OrderStatus.Expired(999L, new OrderStatus.Filled(500L)))
                    .placedAt(100L)
                    .lastUpdatedAt(999L)
                    .coopPeer("PeerName")
                    .expiresAt(7777L)
                    .build();

            JsonObject encoded = Order.CODEC.encodeStart(JsonOps.INSTANCE, expiredOrder).getOrThrow().getAsJsonObject();
            assertEquals("exact", encoded.getAsJsonObject("price").get("type").getAsString());
            assertEquals(1234.5, encoded.getAsJsonObject("price").get("price").getAsDouble());
            assertEquals("on_screen", encoded.getAsJsonObject("slotPosition").get("type").getAsString());
            assertEquals("expired", encoded.getAsJsonObject("status").get("type").getAsString());
            assertEquals("filled", encoded.getAsJsonObject("status").getAsJsonObject("interrupted").get("type").getAsString());
            assertEquals("coop_peer", encoded.getAsJsonObject("attribution").get("type").getAsString());
            assertEquals(7777L, encoded.get("expiresAt").getAsLong());

            assertEquals(expiredOrder, Order.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
        }

        @Test
        void restoresStrictImpliedInvariantWhileSupportingLegacyDecodeViaCodecCreator() {
            assertThrows(IllegalArgumentException.class, () -> new PriceInfo.Implied(100.0, 10, Double.NaN, 100.0));

            JsonObject impliedJson = new JsonObject();
            impliedJson.addProperty("type", "implied");
            impliedJson.addProperty("price", 100.0);
            impliedJson.addProperty("volume", 10);
            PriceInfo.Implied decodedImplied = assertInstanceOf(
                    PriceInfo.Implied.class,
                    PriceInfoCodec.CODEC.parse(JsonOps.INSTANCE, impliedJson).getOrThrow()
            );
            assertEquals(100.0, decodedImplied.pricePerItem());
            assertEquals(10, decodedImplied.volume());
            assertEquals(100.0, decodedImplied.minPrice());
            assertEquals(100.0, decodedImplied.maxPrice());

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

        @ParameterizedTest(name = "{0}")
        @MethodSource("unknownDiscriminatorCases")
        void rejectsUnknownDispatchDiscriminators(UnknownDiscriminatorCase testCase) {
            JsonObject json = new JsonObject();
            json.addProperty("type", testCase.discriminator());
            assertTrue(testCase.codec().parse(JsonOps.INSTANCE, json).isError());
        }

        static Stream<UnknownDiscriminatorCase> unknownDiscriminatorCases() {
            return Stream.of(
                    new UnknownDiscriminatorCase("order_status", OrderStatusCodec.CODEC, "nonexistent"),
                    new UnknownDiscriminatorCase("price_info", PriceInfoCodec.CODEC, "bogus"),
                    new UnknownDiscriminatorCase("attribution", OrderAttributionCodec.CODEC, "stranger"),
                    new UnknownDiscriminatorCase("slot_pos", OrderSlotPositionCodec.CODEC, "limbo")
            );
        }

        static Stream<OrderStatusCase> allOrderStatuses() {
            return Stream.of(
                    new OrderStatusCase("set", OrderStatus.Set.INSTANCE, "set"),
                    new OrderStatusCase("partial", new OrderStatus.Partial(100L, 200L), "partial"),
                    new OrderStatusCase("filled", new OrderStatus.Filled(300L), "filled"),
                    new OrderStatusCase("expired-set", new OrderStatus.Expired(400L, OrderStatus.Set.INSTANCE), "expired"),
                    new OrderStatusCase("expired-partial", new OrderStatus.Expired(500L, new OrderStatus.Partial(10L, 20L)), "expired"),
                    new OrderStatusCase("expired-filled", new OrderStatus.Expired(600L, new OrderStatus.Filled(50L)), "expired"),
                    new OrderStatusCase("cancelled", new OrderStatus.Cancelled(700L), "cancelled"),
                    new OrderStatusCase("claimed", new OrderStatus.Claimed(800L), "claimed")
            );
        }

        record OrderStatusCase(String label, OrderStatus status, String expectedType) {
            @Override
            public String toString() {
                return label;
            }
        }

        record UnknownDiscriminatorCase(String label, Codec<?> codec, String discriminator) {
            @Override
            public String toString() {
                return label + " -> " + discriminator;
            }
        }
    }

    @Nested
    @DisplayName("Snapshot & storage codecs")
    class SnapshotAndStorageCodecs {
        @Test
        void roundTripsBookmarkWithItemStack() {
            Bookmark bookmark = new Bookmark("Diamond", new ItemStack(Items.DIAMOND, 3), "DIAMOND");
            Bookmark decoded = roundTrip(BookmarkCodec.CODEC, bookmark);

            assertEquals("Diamond", decoded.name());
            assertEquals("DIAMOND", decoded.productId());
            assertTrue(ItemStack.isSameItemSameComponents(bookmark.itemStack(), decoded.itemStack()));
            assertEquals(3, decoded.itemStack().getCount());
        }

        @Test
        void roundTripsAllBazaarActivityRecordVariants() {
            UUID buyId = UUID.fromString("11111111-1111-1111-1111-111111111111");
            UUID sellId = UUID.fromString("22222222-2222-2222-2222-222222222222");
            UUID flipId = UUID.fromString("33333333-3333-3333-3333-333333333333");
            UUID instantBuyId = UUID.fromString("44444444-4444-4444-4444-444444444444");
            UUID instantSellId = UUID.fromString("55555555-5555-5555-5555-555555555555");

            List<BazaarActivityRecord> records = List.of(
                    new BazaarActivityRecord.InstantBuy(instantBuyId, "DIAMOND", 1_050.5, 100, 1_000L),
                    new BazaarActivityRecord.InstantSell(instantSellId, "GOLD_INGOT", 987.5, TaxRate.ofPercent(1.25), 50, 2_000L),
                    new BazaarActivityRecord.BuyOrderActivity(
                            buyId,
                            "ENCHANTED_DIAMOND",
                            new BazaarActivityRecord.OrderExecution(
                                    new PriceInfo.Exact(12.5),
                                    100,
                                    80,
                                    60,
                                    3_000L,
                                    3_500L,
                                    new OrderStatus.Partial(3_100L, 3_500L),
                                    OrderAttribution.SelfInCoop.INSTANCE
                            ),
                            20
                    ),
                    new BazaarActivityRecord.SellOfferActivity(
                            sellId,
                            "WHEAT",
                            new BazaarActivityRecord.OrderExecution(
                                    new PriceInfo.Exact(4.2),
                                    64,
                                    32,
                                    0,
                                    4_000L,
                                    5_000L,
                                    new OrderStatus.Expired(5_000L, new OrderStatus.Partial(4_200L, 4_500L)),
                                    OrderAttribution.CoopPeer.of("PeerName")
                            )
                    ),
                    new BazaarActivityRecord.FlipSellActivity(
                            flipId,
                            "ENCHANTED_DIAMOND",
                            new BazaarActivityRecord.OrderExecution(
                                    new PriceInfo.Exact(15.0),
                                    20,
                                    10,
                                    0,
                                    6_000L,
                                    6_500L,
                                    new OrderStatus.Cancelled(6_500L),
                                    OrderAttribution.Self.INSTANCE
                            ),
                            new BazaarActivityRecord.FlipOrigin(buyId, PriceInfo.Unknown.INSTANCE)
                    )
            );

            for (BazaarActivityRecord record : records) {
                JsonObject encoded = BazaarActivityRecord.CODEC.encodeStart(JsonOps.INSTANCE, record)
                        .getOrThrow()
                        .getAsJsonObject();
                if (record instanceof BazaarActivityRecord.OrderActivity) {
                    assertTrue(encoded.has("execution"));
                }

                if (record instanceof BazaarActivityRecord.FlipSellActivity) {
                    assertTrue(encoded.has("origin"));
                }

                assertEquals(record, BazaarActivityRecord.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
            }
        }

        @Test
        void roundTripsSellableItemListWithAndWithoutOtherItems() {
            OrderInfo info = new OrderInfo("Diamond", "DIAMOND", TransactionType.Side.BUY, new PriceInfo.Exact(10.5), 64);

            SellableItemList withoutOther = new SellableItemList(List.of(info), Optional.empty());
            JsonObject encodedWithout = SellableItemListCodec.CODEC.encodeStart(JsonOps.INSTANCE, withoutOther)
                    .getOrThrow()
                    .getAsJsonObject();
            assertFalse(encodedWithout.has("otherItems"));
            assertEquals(withoutOther, SellableItemListCodec.CODEC.parse(JsonOps.INSTANCE, encodedWithout).getOrThrow());

            SellableItemList withOther = new SellableItemList(
                    List.of(info),
                    Optional.of(new SellableItemList.OtherItems(128, 2560.0))
            );
            assertEquals(withOther, roundTrip(SellableItemListCodec.CODEC, withOther));
        }

        @Test
        void defaultsProfileFlagsEnumWhenAbsent() {
            JsonObject json = new JsonObject();
            json.addProperty("isCoop", true);
            ProfileFlagsStorage.Data decoded = ProfileFlagsStorageCodec.Data.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
            assertTrue(decoded.isCoop());
            assertEquals(PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED, decoded.bazaarFlipperTier());

            ProfileFlagsStorage.Data explicit = new ProfileFlagsStorage.Data(false, PlayerAccountUpgrades.BazaarFlipper.SECOND_TIER);
            assertEquals(explicit, roundTrip(ProfileFlagsStorageCodec.Data.CODEC, explicit));

            JsonObject missingRequired = new JsonObject();
            missingRequired.addProperty("bazaarFlipperTier", "FIRST_TIER");
            assertTrue(ProfileFlagsStorageCodec.Data.CODEC.parse(JsonOps.INSTANCE, missingRequired).isError());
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
            assertEquals(NumberScale.MILLION,
                    roundTrip(NumberScaleCodec.CODEC, NumberScale.MILLION));
            assertEquals(PriceType.INSTASELL,
                    roundTrip(PriceTypeCodec.CODEC, PriceType.INSTASELL));
            assertEquals(PriceType.INSTABUY,
                    PriceTypeCodec.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive("INSTABUY")).getOrThrow());
            assertEquals("instasell",
                    PriceTypeCodec.CODEC.encodeStart(JsonOps.INSTANCE, PriceType.INSTASELL).getOrThrow().getAsString());
            assertEquals(TransactionType.BUY_ORDER, roundTrip(TransactionType.CODEC, TransactionType.BUY_ORDER));
            assertEquals(TransactionType.INSTANT_SELL, roundTrip(TransactionType.CODEC, TransactionType.INSTANT_SELL));
            assertTrue(TransactionType.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive("UNKNOWN")).isError());
            assertEquals(TransactionType.Side.SELL,
                    roundTrip(TransactionTypeCodec.Side.CODEC, TransactionType.Side.SELL));
        }

        @Test
        void exposesComposableMapCodecsOnDispatchHierarchies() {
            assertEquals(
                    OrderStatus.Set.INSTANCE,
                    OrderStatusCodec.MAP_CODEC.codec().parse(
                            JsonOps.INSTANCE,
                            OrderStatusCodec.MAP_CODEC.codec().encodeStart(JsonOps.INSTANCE, OrderStatus.Set.INSTANCE).getOrThrow()
                    ).getOrThrow()
            );
            assertEquals(
                    PriceInfo.Unknown.INSTANCE,
                    PriceInfoCodec.MAP_CODEC.codec().parse(
                            JsonOps.INSTANCE,
                            PriceInfoCodec.MAP_CODEC.codec().encodeStart(JsonOps.INSTANCE, PriceInfo.Unknown.INSTANCE).getOrThrow()
                    ).getOrThrow()
            );
            BazaarActivityRecord instantBuy = new BazaarActivityRecord.InstantBuy(
                    UUID.fromString("11111111-1111-1111-1111-111111111111"), "DIAMOND", 100.0, 10, 50L);
            assertEquals(
                    instantBuy,
                    BazaarActivityRecordCodec.MAP_CODEC.codec().parse(
                            JsonOps.INSTANCE,
                            BazaarActivityRecordCodec.MAP_CODEC.codec().encodeStart(JsonOps.INSTANCE, instantBuy).getOrThrow()
                    ).getOrThrow()
            );
        }

        @Test
        void convertsCompactConstructorIllegalArgumentExceptionsIntoDataResultErrors() {
            JsonObject badOrder = new JsonObject();
            badOrder.addProperty("id", "123e4567-e89b-12d3-a456-426614174000");
            badOrder.addProperty("productId", "DIAMOND");
            badOrder.addProperty("side", "BUY");
            badOrder.add("price", PriceInfoCodec.CODEC.encodeStart(JsonOps.INSTANCE, PriceInfo.Unknown.INSTANCE).getOrThrow());
            badOrder.addProperty("originalAmount", -5);
            badOrder.add("progress", OrderProgressCodec.CODEC.encodeStart(JsonOps.INSTANCE, OrderProgress.EMPTY).getOrThrow());
            badOrder.add("slotPosition", OrderSlotPositionCodec.CODEC.encodeStart(JsonOps.INSTANCE, OrderSlotPosition.Unknown.INSTANCE).getOrThrow());
            badOrder.add("status", OrderStatusCodec.CODEC.encodeStart(JsonOps.INSTANCE, OrderStatus.Set.INSTANCE).getOrThrow());
            badOrder.addProperty("placedAt", 10L);
            badOrder.addProperty("lastUpdatedAt", 10L);
            badOrder.add("attribution", OrderAttributionCodec.CODEC.encodeStart(JsonOps.INSTANCE, OrderAttribution.Self.INSTANCE).getOrThrow());

            var orderResult = Order.CODEC.parse(JsonOps.INSTANCE, badOrder);
            assertTrue(orderResult.isError());
            assertTrue(orderResult.error().orElseThrow().message().contains("originalAmount"));

            JsonElement badTax = new JsonPrimitive(-2.0);
            assertTrue(TaxRateCodec.CODEC.parse(JsonOps.INSTANCE, badTax).isError());

            JsonObject badSlot = new JsonObject();
            badSlot.addProperty("type", "on_screen");
            badSlot.addProperty("slot", -1);
            assertTrue(OrderSlotPositionCodec.CODEC.parse(JsonOps.INSTANCE, badSlot).isError());
        }
    }

    private static <T> T roundTrip(Codec<T> codec, T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();
        return codec.parse(JsonOps.INSTANCE, encoded).getOrThrow();
    }
}
