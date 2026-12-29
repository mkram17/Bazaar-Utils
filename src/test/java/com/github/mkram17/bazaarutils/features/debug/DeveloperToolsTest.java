package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.commands.developer.DevEntryArgument;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.logging.DefaultBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("DeveloperTools")
class DeveloperToolsTest {
    @BeforeAll
    static void bootstrapAndLoadEntries() {
        MinecraftTestSupport.bootstrap();
        // Force static initialization of representative @DeveloperTool fields.
        assertNotNull(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS);
        assertNotNull(TaxContext.QUAD_TAXES_OVERRIDE);
        assertNotNull(DefaultBazaarUtilsLogger.PROMOTED_LEVELS);
    }

    @AfterEach
    void restoreDefaults() {
        if (PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.get()) {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
        }
        TaxContext.QUAD_TAXES_OVERRIDE.reset();
        DefaultBazaarUtilsLogger.PROMOTED_LEVELS.reset();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Overrides stream")
    class OverridesStream {
        @Test
        @DisplayName("streams sorted Override snapshots and filters active entries cleanly")
        void streamsSortedActiveOverridesAndClearsWhenRestored() {
            assertTrue(DeveloperTools.overrides().filter(DeveloperTools.EntryState::isActive).findAny().isEmpty());

            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
            TaxContext.QUAD_TAXES_OVERRIDE.set(true);
            DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of(BazaarUtilsLogger.PromotedLogLevel.DEBUG));

            List<String> active = DeveloperTools.overrides()
                    .filter(DeveloperTools.EntryState::isActive)
                    .map(DeveloperTools.EntryState::describe)
                    .toList();
            assertEquals(List.of(
                    "observability/notifications_disable_errors=true",
                    "observability/promote_logging_level=[DEBUG]",
                    "tax/quad_taxes=true"
            ), active);

            DeveloperTools.EntryState inspected = DeveloperTools.EntryState.inspect(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS)
                    .orElseThrow();
            assertTrue(inspected.isActive());
            assertTrue(inspected.tooltip().startsWith("[ON] "), inspected::tooltip);

            restoreDefaults();
            assertTrue(DeveloperTools.overrides().filter(DeveloperTools.EntryState::isActive).findAny().isEmpty());
        }
    }

    @Nested
    @DisplayName("Entry parsing and cursor rewind")
    class EntryParsingAndCursorRewind {
        @Test
        @DisplayName("accepts full and shorthand identifiers for toggles, selects, and multi-selects")
        void acceptsFullAndShorthandIdentifiers() throws CommandSyntaxException {
            var fullToggle = new StringReader("bazaarutils:observability/notifications_disable_errors");
            assertSame(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS, DevEntryArgument.toggles().parse(fullToggle));
            assertFalse(fullToggle.canRead());

            var shortToggle = new StringReader("observability/notifications_disable_errors");
            assertSame(PlayerChat.DISABLE_ERRORS_NOTIFICATIONS, DevEntryArgument.toggles().parse(shortToggle));

            var shortSelect = new StringReader("tax/quad_taxes");
            assertSame(TaxContext.QUAD_TAXES_OVERRIDE, DevEntryArgument.selects().parse(shortSelect));

            var shortMulti = new StringReader("observability/promote_logging_level");
            assertSame(DefaultBazaarUtilsLogger.PROMOTED_LEVELS, DevEntryArgument.multiSelects().parse(shortMulti));
        }

        @Test
        @DisplayName("rewinds cursor to start offset on unknown or empty entry")
        void rewindsCursorOnUnknownOrEmptyEntry() {
            var unknownReader = new StringReader("prefix does/not_exist trailing");
            unknownReader.setCursor(7);
            assertThrows(CommandSyntaxException.class, () -> DevEntryArgument.toggles().parse(unknownReader));
            assertEquals(7, unknownReader.getCursor());

            var emptyReader = new StringReader("prefix ");
            emptyReader.setCursor(7);
            assertThrows(CommandSyntaxException.class, () -> DevEntryArgument.toggles().parse(emptyReader));
            assertEquals(7, emptyReader.getCursor());
        }
    }

    @Nested
    @DisplayName("Option matching and quote stripping")
    class OptionMatchingAndQuotes {
        @Test
        @DisplayName("prefers exact match over case-insensitive match and strips quotes")
        void prefersExactMatchAndStripsQuotes() {
            List<String> options = List.of("alpha", "Alpha", "BETA");

            assertEquals("Alpha", DevEntryArgument.matchOption(options, " \"Alpha\" "));
            assertEquals("BETA", DevEntryArgument.matchOption(options, "beta"));
            assertNull(DevEntryArgument.matchOption(options, "gamma"));
        }

        @ParameterizedTest(name = "stripQuotes({0}) -> {1}")
        @DisplayName("removes only matched outer double quotes")
        @CsvSource(delimiter = '|', value = {
                "\"hello\" | hello",
                "\"\"      | ''",
                "\"unclosed | \"unclosed",
                "plain     | plain"
        })
        void stripsOnlyMatchedOuterQuotes(String input, String expected) {
            assertEquals(expected, DevEntryArgument.stripQuotes(input));
        }
    }

    @Nested
    @DisplayName("Live state suggestion tooltips")
    class LiveStateSuggestions {
        @Test
        @DisplayName("includes live toggle, select, and multi-select state prefixes in tooltips")
        void includesLiveStatePrefixTooltips() {
            PlayerChat.DISABLE_ERRORS_NOTIFICATIONS.toggle();
            TaxContext.QUAD_TAXES_OVERRIDE.set(false);
            DefaultBazaarUtilsLogger.PROMOTED_LEVELS.set(List.of(BazaarUtilsLogger.PromotedLogLevel.TRACE));

            Suggestion toggleTip = DevEntryArgument.toggles()
                    .listSuggestions(null, new SuggestionsBuilder("notifications_disable_errors", 0))
                    .join()
                    .getList()
                    .getFirst();
            assertTrue(toggleTip.getTooltip().getString().startsWith("[ON] "),
                    () -> "Unexpected toggle tooltip: " + toggleTip.getTooltip().getString());

            Suggestion selectTip = DevEntryArgument.selects()
                    .listSuggestions(null, new SuggestionsBuilder("quad_taxes", 0))
                    .join()
                    .getList()
                    .getFirst();
            assertTrue(selectTip.getTooltip().getString().startsWith("[current: false] "),
                    () -> "Unexpected select tooltip: " + selectTip.getTooltip().getString());

            Suggestion multiTip = DevEntryArgument.multiSelects()
                    .listSuggestions(null, new SuggestionsBuilder("promote_logging_level", 0))
                    .join()
                    .getList()
                    .getFirst();
            assertTrue(multiTip.getTooltip().getString().startsWith("[active: TRACE] "),
                    () -> "Unexpected multiselect tooltip: " + multiTip.getTooltip().getString());
        }
    }
}
