package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.MarketDataFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("SellLoreParser")
class SellLoreParserTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Instant-sell and sack container lore")
    class ContainerSellLore {
        private @Nullable MarketDataFixture market;
        private @Nullable PlayerChatFixture playerChat;

        @BeforeAll
        void setUpFixtures() {
            market = new MarketDataFixture();
            playerChat = new PlayerChatFixture();
        }

        @AfterAll
        void tearDownFixtures() {
            if (playerChat != null) {
                playerChat.close();
            }

            if (market != null) {
                market.close();
            }
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(Parser.class)
        @DisplayName("parses quantities, totals, and rounding while separating other items")
        void parsesQuantitiesTotalsAndRoundingWhileSeparatingOtherItems(Parser parser) {
            var parsed = parse(parser, item(
                    "Items to sell:",
                    " 1,234x Enchanted Mithril for 12,345.6 coins",
                    " 300x Other items for 2,345.7 coins",
                    "Click to sell!"));
            assertEquals(1, parsed.items().size());
            var entry = parsed.items().getFirst();
            assertEquals("Enchanted Mithril", entry.getName());
            assertEquals(1234, entry.getVolume());
            assertEquals(10.0, entry.getPricePerItem(), 1e-9);
            assertEquals(new OtherItems(300, 2345.7), parsed.otherItems().orElseThrow());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(Parser.class)
        @DisplayName("returns an empty result when lore is missing")
        void missingLoreReturnsAnEmptyResult(Parser parser) {
            var parsed = parse(parser, item());
            assertTrue(parsed.items().isEmpty());
            assertTrue(parsed.otherItems().isEmpty());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(Parser.class)
        @DisplayName("skips malformed and zero-quantity lines without dropping valid items")
        void malformedAndZeroQuantityLinesAreSkippedWithoutDroppingValidItems(Parser parser) {
            var parsed = parse(parser, item(
                    "The server changed this line",
                    " 5x Broken Item for 1.2.3 coins",
                    " 0x Mithril for 10 coins",
                    " 0x Other items for 0 coins",
                    " 3x Fig Log for 10.1 coins"));
            assertEquals(1, parsed.items().size());
            assertEquals("Fig Log", parsed.items().getFirst().getName());
            assertEquals(3, parsed.items().getFirst().getVolume());
            assertEquals(3.4, parsed.items().getFirst().getPricePerItem(), 1e-9);
            assertTrue(parsed.otherItems().isEmpty());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Product page instant-sell lore")
    class ProductPageLore {
        private @Nullable MarketDataFixture market;
        private @Nullable PlayerChatFixture playerChat;

        @BeforeAll
        void setUpFixtures() {
            market = new MarketDataFixture();
            playerChat = new PlayerChatFixture();
        }

        @AfterAll
        void tearDownFixtures() {
            if (playerChat != null) {
                playerChat.close();
            }

            if (market != null) {
                market.close();
            }
        }

        @Test
        @DisplayName("parses comma-separated amount and decimal total")
        void productPageParsesCommaSeparatedAmountAndDecimalTotal() {
            var result = InstantSellParser.parseProductPageOrder(productItem("Amount: 1,234x", "Total: 12,345.6 coins"))
                    .orElseThrow();
            var entry = result.item();
            assertEquals("Enchanted Mithril", entry.getName());
            assertEquals(1234, entry.getVolume());
            assertEquals(10.0, entry.getPricePerItem(), 1e-9);
            assertTrue(result.observedTax().isEmpty());
        }

        @ParameterizedTest(name = "line=\"{0}\" -> expectedTax={1}")
        @DisplayName("extracts observed tax rate when present")
        @CsvSource({
                "Current tax: 1%, 1.0",
                "Current tax: 1.25%, 1.25",
                "Click to sell!, "
        })
        void productPageExtractsObservedTaxRateWhenPresent(String extraLine, Double expectedPercent) {
            var result = InstantSellParser.parseProductPageOrder(
                            productItem("Amount: 100x", "Total: 1,000 coins", extraLine))
                    .orElseThrow();
            assertEquals(
                    expectedPercent == null ? Optional.empty() : Optional.of(TaxRate.ofPercent(expectedPercent)),
                    result.observedTax());
        }

        @ParameterizedTest(name = "line=\"{0}\"")
        @DisplayName("returns empty when sellable quantity is zero or invalid")
        @ValueSource(strings = {"Amount: 0x", "Amount: unknown", "There are no Buy Orders!", "Inventory: None"})
        void productPageWithNoSellableQuantityOrInvalidAmountReturnsEmpty(String amountLine) {
            assertTrue(InstantSellParser.parseProductPageOrder(productItem(amountLine, "Total: 10 coins")).isEmpty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Parsed parse(Parser parser, ItemInfo item) {
        SellableItemList result = parser == Parser.INSTANT_SELL
                ? InstantSellParser.parseInstantSellOrders(item)
                : SellSacksParser.parseSackOrders(item);
        return new Parsed(
                result.items(),
                result.otherItems().map(other -> new OtherItems(other.volume(), other.totalValue())));
    }

    private static ItemInfo item(String... lines) {
        return ItemInfoFixtures.itemInfo(0, null, lines);
    }

    private static ItemInfo productItem(String amountLine, String totalLine) {
        return ItemInfoFixtures.itemInfo(0, null, "Enchanted Mithril", amountLine, totalLine);
    }

    private static ItemInfo productItem(String amountLine, String totalLine, String extraLine) {
        return ItemInfoFixtures.itemInfo(0, null, "Enchanted Mithril", amountLine, totalLine, extraLine);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private enum Parser { INSTANT_SELL, SELL_SACKS }

    private record OtherItems(int volume, double totalValue) {}

    private record Parsed(List<OrderInfo> items, Optional<OtherItems> otherItems) {}
}
