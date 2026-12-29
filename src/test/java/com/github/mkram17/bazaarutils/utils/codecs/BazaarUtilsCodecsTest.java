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
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.Bookmark;
import com.github.mkram17.bazaarutils.features.gui.buttons.bookmarks.BookmarkCodec;
import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizer;
import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizerCodec;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgradesCodec;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemListCodec;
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
import net.minecraft.resources.Identifier;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Generated codecs & CodecUtils")
class BazaarUtilsCodecsTest {
    @BeforeAll
    static void bootstrapRegistries() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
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

        @ParameterizedTest(name = "unknown discriminator '{0}'")
        @CsvSource(delimiter = '|', value = {
                "order_status | nonexistent",
                "price_info   | bogus",
                "attribution  | stranger",
                "slot_pos     | limbo"
        })
        void rejectsUnknownDispatchDiscriminators(String hierarchy, String discriminator) {
            JsonObject json = new JsonObject();
            json.addProperty("type", discriminator);
            Codec<?> codec = switch (hierarchy) {
                case "order_status" -> OrderStatusCodec.CODEC;
                case "price_info" -> PriceInfoCodec.CODEC;
                case "attribution" -> OrderAttributionCodec.CODEC;
                case "slot_pos" -> OrderSlotPositionCodec.CODEC;
                default -> throw new AssertionError("Unexpected hierarchy: " + hierarchy);
            };

            assertTrue(codec.parse(JsonOps.INSTANCE, json).isError());
        }

        Stream<OrderStatusCase> allOrderStatuses() {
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
        void roundTripsOrderLimitEntryWithZonedDateTime() {
            ZonedDateTime timestamp = ZonedDateTime.of(2026, 12, 26, 9, 30, 0, 0, ZoneOffset.UTC);
            BazaarLimitsVisualizer.OrderLimitEntry entry = new BazaarLimitsVisualizer.OrderLimitEntry(123_456.75, timestamp);

            BazaarLimitsVisualizer.OrderLimitEntry decoded = roundTrip(BazaarLimitsVisualizerCodec.OrderLimitEntry.CODEC, entry);
            assertEquals(entry.price(), decoded.price());
            assertTrue(entry.time().isEqual(decoded.time()));
        }

        @Test
        void roundTripsSellableItemListWithAndWithoutOtherItems() {
            OrderInfo info = new OrderInfo("Diamond", "DIAMOND", TransactionType.Side.BUY, new PriceInfo.Exact(10.5), 64);

            SellableItemList withoutOther = new SellableItemList(List.of(info), Optional.empty());
            JsonObject encodedWithout = SellableItemListCodec.CODEC.encodeStart(JsonOps.INSTANCE, withoutOther)
                    .getOrThrow()
                    .getAsJsonObject();
            assertTrue(!encodedWithout.has("otherItems"));
            assertEquals(withoutOther, SellableItemListCodec.CODEC.parse(JsonOps.INSTANCE, encodedWithout).getOrThrow());

            SellableItemList withOther = new SellableItemList(
                    List.of(info),
                    Optional.of(new SellableItemList.OtherItems(128, 2560.0))
            );
            assertEquals(withOther, roundTrip(SellableItemListCodec.CODEC, withOther));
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
            assertEquals(snapshot, RenderedOrdersAPICodec.OrdersSnapshot.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow());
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

    @Nested
    @DisplayName("Config patch codecs")
    class ConfigPatchCodecs {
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
        void rejectsUnknownPatchType() {
            JsonObject unknown = new JsonObject();
            unknown.addProperty("type", "bazaarutils:unknown_patch");
            assertTrue(Patch.CODEC.parse(JsonOps.INSTANCE, unknown).isError());
        }
    }

    @Nested
    @DisplayName("CodecUtils combinators")
    class CodecUtilsCombinators {
        @Test
        void roundTripsBuiltInUuidIdentifierIntRangeAndZonedDateTimeCodecs() {
            UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174009");
            assertEquals(uuid, roundTrip(CodecUtils.UUID, uuid));

            Identifier id = Identifier.fromNamespaceAndPath("bazaarutils", "sample_entry");
            assertEquals(id, roundTrip(CodecUtils.IDENTIFIER, id));

            InclusiveRange<Integer> range = new InclusiveRange<>(2, 10);
            assertEquals(range, roundTrip(CodecUtils.INT_RANGE, range));

            ZonedDateTime timestamp = ZonedDateTime.of(2026, 6, 15, 12, 0, 30, 0, ZoneOffset.UTC);
            assertTrue(timestamp.isEqual(roundTrip(CodecUtils.ZONED_DATE_TIME, timestamp)));
        }

        @ParameterizedTest(name = "{0} '{1}' -> valid={2}")
        @CsvSource(delimiter = '|', value = {
                "int  | 0                   | true",
                "int  | -42                 | true",
                "int  | abc                 | false",
                "int  | 9999999999999999999 | false",
                "long | 9223372036854775807 | true",
                "long | -1                  | true",
                "long | not-a-long          | false"
        })
        void parsesAndRejectsNumericMapKeys(String kind, String raw, boolean expectValid) {
            Codec<?> codec = "int".equals(kind) ? CodecUtils.INT_KEY : CodecUtils.LONG_KEY;
            var result = codec.parse(JsonOps.INSTANCE, new JsonPrimitive(raw));
            assertEquals(expectValid, result.isSuccess());
        }

        @Test
        void returnsDataResultErrorForMalformedZonedDateTimeAndUnknownEnum() {
            assertTrue(CodecUtils.ZONED_DATE_TIME.parse(JsonOps.INSTANCE, new JsonPrimitive("not-a-timestamp")).isError());

            Codec<TransactionType.Side> sideCodec = CodecUtils.enumCodec(TransactionType.Side.class);
            assertEquals(TransactionType.Side.BUY, sideCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("BUY")).getOrThrow());
            assertTrue(sideCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("UNKNOWN")).isError());

            assertThrows(IllegalStateException.class,
                    () -> CodecUtils.stringRepresentableCodec(CollidingEnum::values));

            Codec<String> nonBlank = CodecUtils.validated(Codec.STRING, value -> {
                if (value.isBlank()) {
                    throw new IllegalArgumentException("must not be blank");
                }
            });
            assertEquals("ok", nonBlank.parse(JsonOps.INSTANCE, new JsonPrimitive("ok")).getOrThrow());
            assertTrue(nonBlank.parse(JsonOps.INSTANCE, new JsonPrimitive("   ")).isError());
        }

        private enum CollidingEnum implements StringRepresentable {
            LOWER("same"),
            UPPER("SAME");

            private final String name;

            CollidingEnum(String name) {
                this.name = name;
            }

            @Override
            public String getSerializedName() {
                return name;
            }
        }

        @Test
        void mutableListReturnsMutableCopyAndImmutableSetDeduplicatesAndLocks() {
            Codec<List<String>> mutableListCodec = CodecUtils.mutableList(Codec.STRING);
            JsonElement listJson = mutableListCodec.encodeStart(JsonOps.INSTANCE, List.of("a", "b")).getOrThrow();
            List<String> decodedList = mutableListCodec.parse(JsonOps.INSTANCE, listJson).getOrThrow();
            decodedList.add("c");
            assertEquals(List.of("a", "b", "c"), decodedList);

            Codec<Set<String>> immutableSetCodec = CodecUtils.immutableSet(Codec.STRING);
            JsonElement dupJson = Codec.STRING.listOf().encodeStart(JsonOps.INSTANCE, List.of("x", "y", "x")).getOrThrow();
            Set<String> decodedSet = immutableSetCodec.parse(JsonOps.INSTANCE, dupJson).getOrThrow();
            assertEquals(Set.of("x", "y"), decodedSet);
            assertThrows(UnsupportedOperationException.class, () -> decodedSet.add("z"));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static <T> T roundTrip(Codec<T> codec, T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();

        return codec.parse(JsonOps.INSTANCE, encoded).getOrThrow();
    }
}
