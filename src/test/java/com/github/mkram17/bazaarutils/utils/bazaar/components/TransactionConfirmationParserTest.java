package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Tag("unit")
@DisplayName("TransactionConfirmationParser")
class TransactionConfirmationParserTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
        BazaarConversionsTestBridge.seedDefaults();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Valid buy and sell confirmations")
    class ValidConfirmations {
        @Test
        @DisplayName("parses valid BUY and SELL confirmations")
        void parsesValidBuyAndSellConfirmations() {
            var buyItem = ItemInfoFixtures.itemInfo(13, "Confirm Buy Order",
                    "§7Price per unit: §63.8 coins",
                    "§7Order: §a71,680x §fFig Log");
            var buyParsed = assertInstanceOf(TransactionConfirmationParser.ParsedConfirmation.Valid.class,
                    TransactionConfirmationParser.parseBuyOrder(buyItem));
            assertFalse(buyParsed.expectsRejection());
            assertEquals(OrderInfo.of("Fig Log", "FIG_LOG", TransactionType.Side.BUY, 3.8, 71_680, true), buyParsed.info());
            assertEquals(Optional.of(buyParsed.info()), buyParsed.validInfo());
            assertFalse(TransactionConfirmationParser.isInvalidConfirmationLore(buyItem));

            var sellItem = ItemInfoFixtures.itemInfo(13, "Confirm Sell Offer",
                    "Price per unit: 12.5 coins",
                    "Selling: 291x Fig Log");
            var sellParsed = assertInstanceOf(TransactionConfirmationParser.ParsedConfirmation.Valid.class,
                    TransactionConfirmationParser.parseSellOffer(sellItem));
            assertEquals(OrderInfo.of("Fig Log", "FIG_LOG", TransactionType.Side.SELL, 12.5, 291, true), sellParsed.info());
        }

        @Test
        @DisplayName("sameSubject matches equivalent drafts including null-product drafts")
        void sameSubjectMatchesEquivalentAndNullProductDrafts() {
            var buyItem = ItemInfoFixtures.itemInfo(13, "Confirm Buy Order",
                    "§7Price per unit: §63.8 coins",
                    "§7Order: §a71,680x §fFig Log");
            var buyParsed = assertInstanceOf(TransactionConfirmationParser.ParsedConfirmation.Valid.class,
                    TransactionConfirmationParser.parseBuyOrder(buyItem));

            var sameAsBuy = new TransactionConfirmationParser.ParsedConfirmation.Rejected(
                    new TransactionConfirmationParser.RawOrderDraft("Fig Log", "FIG_LOG", TransactionType.Side.BUY, 3.8, 71_680),
                    TransactionConfirmationParser.PlacementRejection.MAX_ORDERS_REACHED);
            assertTrue(buyParsed.sameSubject(sameAsBuy));

            var nullProd1 = new TransactionConfirmationParser.ParsedConfirmation.Rejected(
                    new TransactionConfirmationParser.RawOrderDraft("Custom", null, TransactionType.Side.BUY, Double.NaN, 10),
                    TransactionConfirmationParser.PlacementRejection.INVALID_PRICE);
            var nullProd2 = new TransactionConfirmationParser.ParsedConfirmation.Rejected(
                    new TransactionConfirmationParser.RawOrderDraft("Custom", null, TransactionType.Side.BUY, Double.NaN, 10),
                    TransactionConfirmationParser.PlacementRejection.INVALID_PRICE);
            assertTrue(nullProd1.sameSubject(nullProd2));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Placement rejection hints")
    class PlacementRejectionHints {
        @ParameterizedTest(name = "{0}")
        @MethodSource("placementRejectionCases")
        @DisplayName("parses all placement rejection variants and preserves raw draft")
        void parsesAllPlacementRejectionVariantsAndPreservesRawDraft(RejectionCase testCase) {
            var item = ItemInfoFixtures.itemInfo(13, "Confirm", testCase.lore());
            assertTrue(TransactionConfirmationParser.isInvalidConfirmationLore(item));

            var parsed = TransactionConfirmationParser.parse(testCase.side(), item);
            var rejected = assertInstanceOf(TransactionConfirmationParser.ParsedConfirmation.Rejected.class, parsed);
            assertEquals(testCase.expectedRejection(), rejected.rejection());
            assertEquals(Optional.of(testCase.expectedRejection()), rejected.placementRejection());
            assertTrue(rejected.expectsRejection());
            assertTrue(rejected.validInfo().isEmpty());
            assertEquals(testCase.expectsValidOrderInfo(), rejected.orderInfo().isPresent());
            assertEquals(testCase.expectedRawPrice(), rejected.rawPrice());
            assertEquals("FIG_LOG", rejected.productId());
        }

        Stream<RejectionCase> placementRejectionCases() {
            return Stream.of(
                    new RejectionCase(
                            "INVALID_PRICE with negative unit price creates Rejected without touching PriceInfo.Exact",
                            TransactionType.Side.BUY,
                            new String[] {"Price per unit: -5.0 coins", "Order: 100x Fig Log", "Invalid price per unit!"},
                            TransactionConfirmationParser.PlacementRejection.INVALID_PRICE, -5.0, false),
                    new RejectionCase(
                            "NOT_ENOUGH_COINS captures rejection while preserving valid draft OrderInfo",
                            TransactionType.Side.BUY,
                            new String[] {"Price per unit: 10.0 coins", "Order: 1,000x Fig Log", "You don't have enough coins!"},
                            TransactionConfirmationParser.PlacementRejection.NOT_ENOUGH_COINS, 10.0, true),
                    new RejectionCase(
                            "UNDERBIDDING_TOO_MUCH",
                            TransactionType.Side.SELL,
                            new String[] {"Price per unit: 2.0 coins", "Selling: 50x Fig Log", "Underbidding too much!"},
                            TransactionConfirmationParser.PlacementRejection.UNDERBIDDING_TOO_MUCH, 2.0, true),
                    new RejectionCase(
                            "OVERBIDDING_TOO_MUCH",
                            TransactionType.Side.BUY,
                            new String[] {"Price per unit: 50.0 coins", "Order: 50x Fig Log", "Overbidding too much!"},
                            TransactionConfirmationParser.PlacementRejection.OVERBIDDING_TOO_MUCH, 50.0, true),
                    new RejectionCase(
                            "DAILY_LIMIT_REACHED buy coins variant",
                            TransactionType.Side.BUY,
                            new String[] {"Price per unit: 5.0 coins", "Order: 10x Fig Log", "You reached the daily limit of coins you may create orders for on the Bazaar!"},
                            TransactionConfirmationParser.PlacementRejection.DAILY_LIMIT_REACHED, 5.0, true),
                    new RejectionCase(
                            "DAILY_LIMIT_REACHED sell items variant",
                            TransactionType.Side.SELL,
                            new String[] {"Price per unit: 5.0 coins", "Selling: 10x Fig Log", "You reached the daily limit in items value that you may sell on the bazaar!"},
                            TransactionConfirmationParser.PlacementRejection.DAILY_LIMIT_REACHED, 5.0, true),
                    new RejectionCase(
                            "MAX_ORDERS_REACHED",
                            TransactionType.Side.SELL,
                            new String[] {"Price per unit: 12.5 coins", "Selling: 20x Fig Log", "Too many orders!"},
                            TransactionConfirmationParser.PlacementRejection.MAX_ORDERS_REACHED, 12.5, true)
            );
        }

        record RejectionCase(
                String label,
                TransactionType.Side side,
                String[] lore,
                TransactionConfirmationParser.PlacementRejection expectedRejection,
                double expectedRawPrice,
                boolean expectsValidOrderInfo
        ) {
            @Override public String toString() { return label; }
        }
    }

    @Nested
    @DisplayName("Malformed confirmations")
    class MalformedConfirmations {
        @RegisterExtension
        final PlayerChatFixture playerChat = PlayerChatFixture.extension();

        @Test
        @DisplayName("returns Malformed for null, empty, missing lore, non-positive price, or truncated rejection")
        void returnsMalformedForEmptyMissingOrNonPositiveWithoutRejectionHint() {
            assertSame(TransactionConfirmationParser.ParsedConfirmation.Malformed.INSTANCE, TransactionConfirmationParser.parseBuyOrder(null));
            assertSame(TransactionConfirmationParser.ParsedConfirmation.Malformed.INSTANCE,
                    TransactionConfirmationParser.parseSellOffer(new ItemInfo(13, ItemStack.EMPTY)));

            var missingLore = ItemInfoFixtures.itemInfo(13, "Confirm", "Random text");
            assertSame(TransactionConfirmationParser.ParsedConfirmation.Malformed.INSTANCE,
                    TransactionConfirmationParser.parseBuyOrder(missingLore));

            var nonPositive = ItemInfoFixtures.itemInfo(13, "Confirm",
                    "Price per unit: 0.0 coins", "Order: 10x Fig Log");
            assertSame(TransactionConfirmationParser.ParsedConfirmation.Malformed.INSTANCE,
                    TransactionConfirmationParser.parseBuyOrder(nonPositive));

            var truncatedRejected = ItemInfoFixtures.itemInfo(13, "Confirm",
                    "Too many orders!");
            assertSame(TransactionConfirmationParser.ParsedConfirmation.Malformed.INSTANCE,
                    TransactionConfirmationParser.parseBuyOrder(truncatedRejected));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Flip sign price parsing")
    class FlipPriceParsing {
        @ParameterizedTest(name = "{0}")
        @MethodSource("flipPriceCases")
        @DisplayName("parses line[0] only and maps Valid, Empty, and Malformed states")
        void parsesFlipSignLine0Only(FlipPriceCase testCase) {
            var parsed = TransactionConfirmationParser.parseFlipPrice(testCase.lines());
            assertEquals(testCase.expected(), parsed);
            if (parsed instanceof TransactionConfirmationParser.ParsedFlipPrice.Submitted submitted) {
                assertEquals(parsed instanceof TransactionConfirmationParser.ParsedFlipPrice.Malformed, submitted.expectsRejection());
                assertEquals(parsed instanceof TransactionConfirmationParser.ParsedFlipPrice.Valid, submitted.validPrice().isPresent());
            }
        }

        Stream<FlipPriceCase> flipPriceCases() {
            return Stream.of(
                    new FlipPriceCase("empty array returns Empty", new String[0], TransactionConfirmationParser.ParsedFlipPrice.Empty.INSTANCE),
                    new FlipPriceCase("null or blank line0 returns Empty", new String[] {"   ", "10.0"}, TransactionConfirmationParser.ParsedFlipPrice.Empty.INSTANCE),
                    new FlipPriceCase("valid line0 ignores prompt lines[1..3]",
                            new String[] {"§a1,234.5", "^^^^^", "999.9", "Enter price"},
                            new TransactionConfirmationParser.ParsedFlipPrice.Valid(1_234.5)),
                    new FlipPriceCase("supports k/m/b shorthands",
                            new String[] {"1.5m"},
                            new TransactionConfirmationParser.ParsedFlipPrice.Valid(1_500_000.0)),
                    new FlipPriceCase("sub-0.1 value returns Malformed",
                            new String[] {"0.05"},
                            new TransactionConfirmationParser.ParsedFlipPrice.Malformed("0.05")),
                    new FlipPriceCase("negative value returns Malformed",
                            new String[] {"-10.0"},
                            new TransactionConfirmationParser.ParsedFlipPrice.Malformed("-10.0")),
                    new FlipPriceCase("non-numeric input returns Malformed",
                            new String[] {"abc"},
                            new TransactionConfirmationParser.ParsedFlipPrice.Malformed("abc"))
            );
        }

        record FlipPriceCase(String label, String[] lines, TransactionConfirmationParser.ParsedFlipPrice expected) {
            @Override public String toString() { return label; }
        }
    }
}
