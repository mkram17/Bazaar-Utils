package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("PageSummaryParser")
class PageSummaryParserTest {
    @BeforeAll
    void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Valid price level lines")
    class ValidPriceLevelLines {
        @RegisterExtension
        final PlayerChatFixture playerChat = PlayerChatFixture.extension();

        @ParameterizedTest(name = "{0}")
        @MethodSource("validSummaryLoreCases")
        @DisplayName("parses plural and singular levels with commas and formatting codes")
        void parsesPluralAndSingularLevels(
                String[] bidLore,
                String[] askLore,
                List<PageSummaryParser.PageSummaryResult.ParsedLevel> expectedBids,
                List<PageSummaryParser.PageSummaryResult.ParsedLevel> expectedAsks
        ) {
            var buyItem = ItemInfoFixtures.itemInfo(10, "Buy Order", bidLore);
            var sellItem = ItemInfoFixtures.itemInfo(12, "Sell Offer", askLore);

            var result = PageSummaryParser.parseItemPage(buyItem, sellItem);
            assertEquals(expectedBids, result.bidLevels());
            assertEquals(expectedAsks, result.askLevels());
        }

        Stream<Arguments> validSummaryLoreCases() {
            return Stream.of(
                    Arguments.of(
                            Named.of("plural and singular formatted levels with commas",
                                    new String[] {
                                            "§7Buy Orders",
                                            "  §7- §62.0 coins each §8| §a714,072x §7in §e10 orders  ",
                                            "§7- §61.5 coins each §8| §a1x §7in §e1 order"
                                    }),
                            new String[] {
                                    "§7Sell Offers",
                                    "§7- §614.6 coins each §8| §a37x §7from §e1 offer",
                                    "§7- §615 coins each §8| §a1,250x §7from §e4 offers"
                            },
                            List.of(
                                    new PageSummaryParser.PageSummaryResult.ParsedLevel(2.0, 714_072L, 10),
                                    new PageSummaryParser.PageSummaryResult.ParsedLevel(1.5, 1L, 1)),
                            List.of(
                                    new PageSummaryParser.PageSummaryResult.ParsedLevel(14.6, 37L, 1),
                                    new PageSummaryParser.PageSummaryResult.ParsedLevel(15.0, 1_250L, 4)))
            );
        }
    }

    @Nested
    @DisplayName("Anchoring and noise filtering")
    class AnchoringAndNoiseFiltering {
        @RegisterExtension
        final PlayerChatFixture playerChat = PlayerChatFixture.extension();

        @Test
        @DisplayName("anchored regex rejects trailing junk and skips noise lines")
        void anchoredRegexRejectsTrailingJunkAndSkipsNoise() {
            var buyItem = ItemInfoFixtures.itemInfo(10, "Buy Order",
                    "Top Orders:",
                    "- 5.0 coins each | 100x in 2 orders (trailing junk)",
                    "- 4.0 coins each | 50x in 1 order",
                    "Click to place order!");
            var sellItem = ItemInfoFixtures.itemInfo(12, "Sell Offer",
                    "- 6.0 coins each | 200x from 3 offers extra",
                    "",
                    "- 7.5 coins each | 80x from 2 offers");

            var result = PageSummaryParser.parseItemPage(buyItem, sellItem);
            assertEquals(List.of(new PageSummaryParser.PageSummaryResult.ParsedLevel(4.0, 50L, 1)), result.bidLevels());
            assertEquals(List.of(new PageSummaryParser.PageSummaryResult.ParsedLevel(7.5, 80L, 2)), result.askLevels());
        }

        @Test
        @DisplayName("empty item stacks yield empty bid and ask lists")
        void emptyStacksReturnEmptyLists() {
            var emptyResult = PageSummaryParser.parseItemPage(
                    new ItemInfo(10, ItemStack.EMPTY),
                    new ItemInfo(12, ItemStack.EMPTY));
            assertTrue(emptyResult.bidLevels().isEmpty());
            assertTrue(emptyResult.askLevels().isEmpty());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("PriceLevel conversion")
    class ToPriceLevelConversion {
        @Test
        @DisplayName("toPriceLevel preserves unit price, volume, order count, and origin")
        void toPriceLevelPreservesFields() {
            var origin = new BazaarDataOrigin.PageSummary(12_345L);
            var parsed = new PageSummaryParser.PageSummaryResult.ParsedLevel(14.6, 37L, 1);
            var priceLevel = parsed.toPriceLevel(origin);

            assertEquals(14.6, priceLevel.pricePerUnit());
            assertEquals(37L, priceLevel.totalVolume());
            assertEquals(1, priceLevel.orderCount());
            assertEquals(origin, priceLevel.origin());
        }
    }
}
