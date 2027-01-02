package com.github.mkram17.bazaarutils.utils.bazaar.components;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;

import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Locale;
import java.util.OptionalDouble;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("TransactionOptionParser")
class TransactionOptionParserTest {
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("findOptionAmount")
    class OptionAmount {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @CsvSource(delimiter = '|', nullValues = "null", value = {
                "Amount: 64x       | 64.0",
                "Amount: 1,024x    | 1024.0",
                "Amount: 12.5x     | 12.5",
                "§7Amount: §a256x  | 256.0",
                "Amount: 1.2.3x    | null",
                "Unrelated line    | null",
                "''                | null"
        })
        @DisplayName("parses valid option amounts and returns empty on missing or malformed lore")
        void parsesOptionAmounts(String loreLine, Double expected) {
            ItemStack stack = loreLine.isEmpty()
                    ? ItemInfoFixtures.itemStack("Fill my inventory!")
                    : ItemInfoFixtures.itemStack("Fill my inventory!", loreLine);

            assertEquals(expected != null ? OptionalDouble.of(expected) : OptionalDouble.empty(), TransactionOptionParser.findOptionAmount(stack));
        }

        @Test
        @DisplayName("remains invariant under non-US JVM default locales")
        void invariantUnderGermanLocale() {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(Locale.GERMANY);
                ItemStack stack = ItemInfoFixtures.itemStack("Fill my inventory!", "Amount: 1,234.5x");
                assertEquals(OptionalDouble.of(1234.5), TransactionOptionParser.findOptionAmount(stack));
                ItemStack limitStack = ItemInfoFixtures.itemStack("Custom Amount", "Buy up to 71,680x.");
                assertEquals(OptionalInt.of(71_680), TransactionOptionParser.findBuyOrderAmountLimit(limitStack));
            } finally {
                Locale.setDefault(previous);
            }
        }
    }

    @Nested
    @DisplayName("findBuyOrderAmountLimit")
    class BuyOrderAmountLimit {
        @ParameterizedTest(name = "\"{0}\" -> {1}")
        @CsvSource(delimiter = '|', nullValues = "null", value = {
                "Buy up to 71,680x. | 71680",
                "Buy up to 500x.    | 500",
                "Buy up to 500x     | null",
                "Buy up to abc.     | null",
                "Custom Amount      | null"
        })
        @DisplayName("parses valid purchase limits requiring the trailing period")
        void parsesPurchaseLimits(String loreLine, Integer expected) {
            ItemStack stack = ItemInfoFixtures.itemStack("Custom Amount", loreLine);
            assertEquals(expected != null ? OptionalInt.of(expected) : OptionalInt.empty(), TransactionOptionParser.findBuyOrderAmountLimit(stack));
        }
    }
}
