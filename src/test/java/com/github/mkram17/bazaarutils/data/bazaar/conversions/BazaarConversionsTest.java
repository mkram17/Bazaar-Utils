package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.logging.RecordingBazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("BazaarConversions — product ID and display name cache")
class BazaarConversionsTest {
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Loading and bidirectional lookup")
    class LoadingAndLookup {
        @Test
        @DisplayName("Populates lowercase name-to-ID and exact ID-to-name maps and resets hint throttle")
        void populatesBidirectionalCachesAndResetsThrottle() {
            JsonObject json = new JsonObject();
            json.addProperty("MITHRIL", "Mithril");
            json.addProperty("ENCHANTED_SUGAR", "Enchanted Sugar");
            json.addProperty("BOOSTER_COOKIE", "Booster Cookie");

            BazaarConversions.load(json);

            assertEquals(List.of("unresolved-product-hint"), playerChat.resetThrottleKeys());

            assertTrue(BazaarConversions.isLoaded());
            assertEquals("MITHRIL", BazaarConversions.getNameToProductIdCache().get("mithril"));
            assertEquals("ENCHANTED_SUGAR", BazaarConversions.getNameToProductIdCache().get("enchanted sugar"));
            assertEquals("BOOSTER_COOKIE", BazaarConversions.getNameToProductIdCache().get("booster cookie"));
            assertNull(BazaarConversions.getNameToProductIdCache().get("Mithril"));

            assertEquals("Mithril", BazaarConversions.getProductIdToNameCache().get("MITHRIL"));
            assertEquals("Enchanted Sugar", BazaarConversions.getProductIdToNameCache().get("ENCHANTED_SUGAR"));
            assertEquals("Booster Cookie", BazaarConversions.getProductIdToNameCache().get("BOOSTER_COOKIE"));
        }

        @Test
        @DisplayName("Ignores non-primitive JSON values while keeping valid entries")
        void ignoresNonPrimitiveValues() {
            JsonObject json = new JsonObject();
            json.addProperty("MITHRIL", "Mithril");
            json.add("NESTED_OBJECT", new JsonObject());
            json.add("NESTED_ARRAY", new JsonArray());
            json.add("NULL_ENTRY", JsonNull.INSTANCE);

            BazaarConversions.load(json);

            assertEquals(1, BazaarConversions.getProductIdToNameCache().size());
            assertEquals("Mithril", BazaarConversions.getProductIdToNameCache().get("MITHRIL"));
            assertEquals(1, BazaarConversions.getNameToProductIdCache().size());
            assertEquals("MITHRIL", BazaarConversions.getNameToProductIdCache().get("mithril"));
        }

        @Test
        @DisplayName("Resolves case-insensitive display name collisions by keeping the last entry")
        void resolvesDisplayNameCollisionsKeepingLast() {
            JsonObject json = new JsonObject();
            json.addProperty("OLD_ITEM", "Shared Name");
            json.addProperty("NEW_ITEM", "shared name");

            BazaarConversions.load(json);

            assertEquals("NEW_ITEM", BazaarConversions.getNameToProductIdCache().get("shared name"));
            assertEquals(2, BazaarConversions.getProductIdToNameCache().size());
            assertEquals("Shared Name", BazaarConversions.getProductIdToNameCache().get("OLD_ITEM"));
            assertEquals("shared name", BazaarConversions.getProductIdToNameCache().get("NEW_ITEM"));
        }

        @Test
        @DisplayName("Reload atomically replaces previous cache entries")
        void reloadReplacesPreviousEntries() {
            JsonObject first = new JsonObject();
            first.addProperty("FIRST_ITEM", "First Item");
            JsonObject second = new JsonObject();
            second.addProperty("SECOND_ITEM", "Second Item");

            BazaarConversions.load(first);
            BazaarConversions.load(second);

            assertNull(BazaarConversions.getProductIdToNameCache().get("FIRST_ITEM"));
            assertNull(BazaarConversions.getNameToProductIdCache().get("first item"));
            assertEquals("Second Item", BazaarConversions.getProductIdToNameCache().get("SECOND_ITEM"));
            assertEquals("SECOND_ITEM", BazaarConversions.getNameToProductIdCache().get("second item"));
        }
    }

    @Nested
    @DisplayName("Unresolved product reporting")
    class UnresolvedProductReporting {
        @Test
        @DisplayName("Logs throttled warning with cache size and sends clickable updateresources chat hint")
        void reportsUnresolvedProductWithThrottledLogAndChatHint() {
            JsonObject json = new JsonObject();
            json.addProperty("MITHRIL", "Mithril");
            json.addProperty("ENCHANTED_COAL", "Enchanted Coal");
            RecordingBazaarUtilsLogger recordingLogger = new RecordingBazaarUtilsLogger();

            BazaarConversions.load(json);

            BazaarConversions.reportUnresolvedProduct(recordingLogger.logger(), "Mystery Relic");
            BazaarConversions.reportUnresolvedProduct(recordingLogger.logger(), "Mystery Relic");

            assertEquals(1, recordingLogger.warnings().size());
            recordingLogger.assertWarningContaining("Unresolved product display name 'Mystery Relic' (conversions cache=2)");
            recordingLogger.assertNoErrors();

            recordingLogger.advanceClock(Duration.ofMinutes(1));
            BazaarConversions.reportUnresolvedProduct(recordingLogger.logger(), "Mystery Relic");
            assertEquals(2, recordingLogger.warnings().size());

            assertEquals(3, playerChat.throttledCommands().size());
            var lastCommand = playerChat.throttledCommands().getLast();
            assertEquals("unresolved-product-hint", lastCommand.key());
            assertEquals(Duration.ofMinutes(5), lastCommand.interval());
            assertEquals("bu updateresources", lastCommand.command());

            MutableComponent hint = lastCommand.message();
            assertTrue(hint.getString().contains("Mystery Relic"));
            assertTrue(hint.getString().contains("/bu updateresources"));
            assertEquals(TextColor.fromLegacyFormat(ChatFormatting.YELLOW), hint.getStyle().getColor());
        }
    }

    @Nested
    @DisplayName("Load failure recovery")
    class LoadFailureHandling {
        @Test
        @DisplayName("Reports error via PlayerChat without throwing when load encounters an exception")
        void reportsErrorWhenLoadFails() {
            JsonObject initial = new JsonObject();
            initial.addProperty("MITHRIL", "Mithril");
            JsonObject next = new JsonObject();
            next.addProperty("ENCHANTED_GOLD", "Enchanted Gold");

            BazaarConversions.load(initial);
            playerChat.mock().when(() -> PlayerChat.resetThrottle("unresolved-product-hint"))
                    .thenThrow(new IllegalStateException("throttle failure"));

            assertDoesNotThrow(() -> BazaarConversions.load(next));

            var error = playerChat.assertError(ErrorSource.of("data/conversions/load"));
            assertEquals(
                    "Failed to load resource cache — most features will not work. Try /bu updateresources or restart the game",
                    error.message());
            assertInstanceOf(IllegalStateException.class, error.cause());
            assertNotNull(error.report());
        }
    }

    @Nested
    @DisplayName("GenerationKeyed tracking")
    class GenerationTracking {
        @Test
        @DisplayName("bumps generation on successful load and does not bump when load fails before cache replacement")
        void bumpsOnlyOnSuccessfulLoad() {
            GenerationKeyed.Token before = BazaarConversions.generation();
            assertSame(before, BazaarConversions.INSTANCE.getGeneration());

            JsonObject valid = new JsonObject();
            valid.addProperty("MITHRIL", "Mithril");
            BazaarConversions.load(valid);

            GenerationKeyed.Token afterValid = BazaarConversions.generation();
            assertNotSame(before, afterValid);
            assertSame(afterValid, BazaarConversions.INSTANCE.getGeneration());
            assertTrue(afterValid.id() > before.id());

            JsonObject corrupt = mock(JsonObject.class);
            when(corrupt.size()).thenReturn(1);
            when(corrupt.keySet()).thenThrow(new IllegalStateException("corrupt json"));

            BazaarConversions.load(corrupt);
            assertSame(afterValid, BazaarConversions.generation());
            playerChat.assertError(ErrorSource.of("data/conversions/load"));
        }
    }
}
