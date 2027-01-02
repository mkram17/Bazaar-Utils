package com.github.mkram17.bazaarutils.commands.debug;

import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("DebugCommands.TargetArgument")
class DebugCommandsTest {
    private static final DebugDumpTopic GENERAL = DebugDumpTopic.of("system/general", "General");
    private static final DebugDumpTopic API = DebugDumpTopic.of("data/api", "API");
    private static final DebugDumpTopic REQUESTS = DebugDumpTopic.of("orders/requests", "Request Buffer");
    private static final DebugDumpTopic RESOLUTION = DebugDumpTopic.of("orders/resolution", "Resolution");
    private static final DebugDumpTopic SCREEN_HISTORY = DebugDumpTopic.of("screen/history", "Screen: History");
    private static final DebugDumpTopic SCREEN_ORDERS = DebugDumpTopic.of("screen/orders", "Screen: Orders", false);
    private static final DebugDumpTopic SCREEN_SELLABLE = DebugDumpTopic.of("screen/sellable", "Screen: Sellable", false);
    private static final DebugDumpTopic ADDON_TOPIC = DebugDumpTopic.of(
            Identifier.fromNamespaceAndPath("myaddon", "cache/state"), "Addon Cache");

    private static final DebugDumps DUMPS = new DebugDumps(List.of(
            stubEntry(GENERAL),
            stubEntry(API),
            stubEntry(REQUESTS),
            stubEntry(RESOLUTION),
            stubEntry(SCREEN_HISTORY),
            stubEntry(SCREEN_ORDERS),
            stubEntry(SCREEN_SELLABLE),
            stubEntry(ADDON_TOPIC)
    ));

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Target parsing and cursor rewind")
    class Parsing {
        @Test
        @DisplayName("accepts full and shorthand identifiers for topics, derived groups, and custom namespaces")
        void acceptsTopicsAndGroups() throws CommandSyntaxException {
            var arg = DebugCommands.TargetArgument.of(DUMPS);

            var fullTopic = new StringReader("bazaarutils:system/general");
            assertEquals(GENERAL, arg.parse(fullTopic).key());
            assertFalse(fullTopic.canRead());

            var shortTopic = new StringReader("screen/orders");
            assertInstanceOf(DebugCommands.Target.Entry.class, arg.parse(shortTopic));
            assertEquals(SCREEN_ORDERS, arg.parse(new StringReader("screen/orders")).key());

            var fullGroup = new StringReader("bazaarutils:orders");
            assertInstanceOf(DebugCommands.Target.Group.class, arg.parse(fullGroup));
            assertEquals(DiagnosticKey.dump("orders").id(), arg.parse(new StringReader("bazaarutils:orders")).key().id());

            var shortGroup = new StringReader("data");
            assertInstanceOf(DebugCommands.Target.Group.class, arg.parse(shortGroup));
            assertEquals(DiagnosticKey.dump("data").id(), arg.parse(new StringReader("data")).key().id());

            var addonTopic = new StringReader("myaddon:cache/state");
            assertEquals(ADDON_TOPIC, arg.parse(addonTopic).key());
        }

        @Test
        @DisplayName("rewinds cursor on unknown or empty target")
        void rewindsCursorOnInvalidInput() {
            var arg = DebugCommands.TargetArgument.of(DUMPS);

            var unknownReader = new StringReader("prefix does/not_exist trailing");
            unknownReader.setCursor(7);
            assertThrows(CommandSyntaxException.class, () -> arg.parse(unknownReader));
            assertEquals(7, unknownReader.getCursor());

            var emptyReader = new StringReader("prefix ");
            emptyReader.setCursor(7);
            assertThrows(CommandSyntaxException.class, () -> arg.parse(emptyReader));
            assertEquals(7, emptyReader.getCursor());
        }
    }

    @Nested
    @DisplayName("Suggestions and tooltips")
    class Suggestions {
        @Test
        @DisplayName("matches substrings against full and shorthand paths and always suggests full identifiers")
        void suggestsFullIdentifiersForShorthandAndPrefixedQueries() {
            var arg = DebugCommands.TargetArgument.of(DUMPS);

            List<Suggestion> shortOrd = arg
                    .listSuggestions(null, new SuggestionsBuilder("ord", 0))
                    .join()
                    .getList();
            assertEquals(List.of(
                            "bazaarutils:orders",
                            "bazaarutils:orders/requests",
                            "bazaarutils:orders/resolution",
                            "bazaarutils:screen/orders"),
                    shortOrd.stream().map(Suggestion::getText).toList());
            for (Suggestion suggestion : shortOrd) {
                assertNotNull(suggestion.getTooltip());
                assertFalse(suggestion.getTooltip().getString().isBlank());
            }

            List<Suggestion> prefixedScreen = arg
                    .listSuggestions(null, new SuggestionsBuilder("bazaarutils:scr", 0))
                    .join()
                    .getList();
            assertEquals(List.of(
                            "bazaarutils:screen",
                            "bazaarutils:screen/history",
                            "bazaarutils:screen/orders",
                            "bazaarutils:screen/sellable"),
                    prefixedScreen.stream().map(Suggestion::getText).toList());
            for (Suggestion suggestion : prefixedScreen) {
                assertNotNull(suggestion.getTooltip());
                assertFalse(suggestion.getTooltip().getString().isBlank());
            }

            List<Suggestion> addonSuggestions = arg
                    .listSuggestions(null, new SuggestionsBuilder("myaddon:", 0))
                    .join()
                    .getList();
            assertEquals(List.of("myaddon:cache", "myaddon:cache/state"),
                    addonSuggestions.stream().map(Suggestion::getText).toList());
        }
    }

    private static DebugDumpEntry stubEntry(DebugDumpTopic topic) {
        return DebugDumpEntry.live(topic, dump -> dump.field("Topic", topic.key()));
    }
}
