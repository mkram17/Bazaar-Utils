package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("CommandSuggestionProvider")
class CommandSuggestionProviderTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Iterable suggestion provider")
    class IterableProvider {
        @Test
        @DisplayName("matches case-insensitive substrings, strips leading quotes, and skips nulls")
        void matchesSubstringsStripsQuoteAndSkipsNulls() {
            List<Entry> entries = List.of(
                    new Entry("Mithril Ore", "ORE_ALIAS", "Mining item"),
                    new Entry("Enchanted Diamond", "ENCHANTED_DIAMOND", "Gem"),
                    new Entry("Booster Cookie", null, null),
                    new Entry(null, "NULL_VALUE", "Should be skipped")
            );

            var provider = IterableSuggestionProvider.of(
                    () -> entries,
                    Entry::value,
                    Entry::alias,
                    entry -> entry.tooltip() != null ? Component.literal(entry.tooltip()) : null
            );

            // Matches primary value case-insensitively with leading quote stripped.
            List<Suggestion> quotedMatch = provider.getSuggestions(null, new SuggestionsBuilder("\"mith", 0))
                    .join()
                    .getList();
            assertEquals(1, quotedMatch.size());
            assertEquals("Mithril Ore", quotedMatch.getFirst().getText());
            assertEquals("Mining item", quotedMatch.getFirst().getTooltip().getString());

            // Falls back to matchTextMapper when primary value does not match substring boundary.
            List<Suggestion> aliasMatch = provider.getSuggestions(null, new SuggestionsBuilder("diamond", 0))
                    .join()
                    .getList();
            assertEquals(1, aliasMatch.size());
            assertEquals("Enchanted Diamond", aliasMatch.getFirst().getText());

            // Empty remaining matches all non-null values (sorted alphabetically by Brigadier) and skips null values.
            List<Suggestion> all = provider.getSuggestions(null, new SuggestionsBuilder("", 0))
                    .join()
                    .getList();
            assertEquals(List.of("Booster Cookie", "Enchanted Diamond", "Mithril Ore"),
                    all.stream().map(Suggestion::getText).toList());
            assertNull(all.getFirst().getTooltip());
        }
    }

    @Nested
    @DisplayName("Escaped suggestion provider")
    class EscapedProvider {
        @Test
        @DisplayName("quotes suggestion values containing spaces")
        void quotesValuesWithSpaces() {
            var provider = IterableSuggestionProvider.of(
                    () -> List.of("Mithril Block", "Mithril"),
                    Function.identity()
            ).escaped();

            List<Suggestion> suggestions = provider.getSuggestions(null, new SuggestionsBuilder("mith", 0))
                    .join()
                    .getList();

            assertEquals(List.of("\"Mithril Block\"", "Mithril"),
                    suggestions.stream().map(Suggestion::getText).toList());
        }
    }

    @Nested
    @DisplayName("Layered suggestion provider")
    class LayeredProvider {
        @Test
        @DisplayName("returns empty suggestions when constructed with no providers")
        void returnsEmptyWhenNoProviders() throws CommandSyntaxException {
            var layered = LayeredSuggestionProvider.of();

            var result = layered.getSuggestions(null, new SuggestionsBuilder("/bu ", 4)).join();

            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("delegates directly to a single provider without wrapping its future")
        void delegatesDirectlyForSingleProvider() throws CommandSyntaxException {
            var direct = new SuggestionsBuilder("/bu ", 4).suggest("orders").buildFuture();
            var layered = LayeredSuggestionProvider.of((context, builder) -> direct);

            var returned = layered.getSuggestions(null, new SuggestionsBuilder("/bu ", 4));

            assertSame(direct, returned);
        }

        @Test
        @DisplayName("merges suggestions from child providers at the builder start offset")
        void mergesSuggestionsAtBuilderStartOffset() throws CommandSyntaxException {
            var p1 = IterableSuggestionProvider.of(() -> List.of("alpha", "gamma"), Function.identity());
            var p2 = IterableSuggestionProvider.of(() -> List.of("beta", "alpha-2"), Function.identity());
            var layered = LayeredSuggestionProvider.of(p1, p2);

            String input = "/bu dev a";
            SuggestionsBuilder builder = new SuggestionsBuilder(input, 8);
            List<Suggestion> merged = layered.getSuggestions(null, builder).join().getList();

            assertEquals(List.of("alpha", "alpha-2"),
                    merged.stream().map(Suggestion::getText).toList());
            assertTrue(merged.stream().allMatch(suggestion -> suggestion.getRange().getStart() == 8));
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record Entry(String value, String alias, String tooltip) {}
}
