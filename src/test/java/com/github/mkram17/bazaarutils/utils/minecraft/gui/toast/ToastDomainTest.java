package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.ItemsRepoFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.time.Duration;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@Tag("unit")
@DisplayName("Toast domain and banner lifecycle")
class ToastDomainTest {
    @RegisterExtension
    final ItemsRepoFixture itemsRepo = ItemsRepoFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ToastCue & ToastHolder defaults")
    class ToastCuesAndHolders {
        @Test
        @DisplayName("rejects zero and negative durations")
        void rejectsNonPositiveDurations() {
            assertThrows(IllegalArgumentException.class,
                    () -> ToastCue.builder(Component.literal("Title")).duration(Duration.ZERO).build());
            assertThrows(IllegalArgumentException.class,
                    () -> ToastCue.builder(Component.literal("Title")).duration(Duration.ofMillis(-1)).build());
        }

        @Test
        @DisplayName("resolves liveTitle and liveBody hooks with static fallback on null")
        void resolvesLiveTextHooksWithFallback() {
            ToastCue cue = ToastCue.builder(Component.literal("Static Title"))
                    .body(Component.literal("Static Body"))
                    .liveTitle(elapsed -> elapsed >= 1000L ? Component.literal("Live " + elapsed) : null)
                    .liveBody(elapsed -> elapsed >= 2000L ? Component.literal("Body " + elapsed) : null)
                    .build();

            assertEquals("Static Title", cue.getTitle(500L).getString());
            assertEquals("Live 1000", cue.getTitle(1000L).getString());
            assertEquals("Static Body", cue.getBody(500L).orElseThrow().getString());
            assertEquals("Body 2500", cue.getBody(2500L).orElseThrow().getString());
        }

        @Test
        @DisplayName("preserves identity on same withVanillaSound and propagates flag through merged default wrappers")
        void withVanillaSoundPreservesIdentityAndMerge() {
            ToastCue cue = ToastCue.of(Component.literal("Alert"), null);
            assertSame(cue, cue.withVanillaSound(true));

            ToastHolder silenced = cue.withVanillaSound(false);
            assertNotSame(cue, silenced);
            assertFalse(silenced.playVanillaSound());
            assertSame(silenced, silenced.withVanillaSound(false));

            ToastHolder custom = new ToastHolder() {
                @Override
                public @NotNull Component getTitle() {
                    return Component.literal("Base");
                }

                @Override
                public @NotNull Optional<ToastHolder> merge(@NotNull ToastHolder incoming) {
                    return Optional.of(ToastCue.of(Component.literal("Merged"), null));
                }
            };
            assertSame(custom, custom.withVanillaSound(true));

            ToastHolder wrapped = custom.withVanillaSound(false);
            assertFalse(wrapped.playVanillaSound());
            ToastHolder merged = wrapped.merge(cue).orElseThrow();
            assertEquals("Merged", merged.getTitle().getString());
            assertFalse(merged.playVanillaSound());
        }
    }

    @Nested
    @DisplayName("ToastIcon")
    class ToastIcons {
        @ParameterizedTest(name = "id=\"{0}\"")
        @ValueSource(strings = {" ", "\t"})
        @DisplayName("returns NONE for null, empty, or blank factory inputs")
        @NullAndEmptySource
        void returnsNoneForEmptyInputs(String blankId) {
            assertSame(ToastIcon.NONE, ToastIcon.none());
            assertSame(ToastIcon.NONE, ToastIcon.of((ItemRef) null));
            assertSame(ToastIcon.NONE, ToastIcon.of((ItemStackTemplate) null));
            assertSame(ToastIcon.NONE, ToastIcon.of((ItemStack) null));
            assertSame(ToastIcon.NONE, ToastIcon.of(ItemStack.EMPTY));
            assertSame(ToastIcon.NONE, ToastIcon.byItemId(blankId));
            assertFalse(ToastIcon.NONE.isPresent());
            assertEquals("none", ToastIcon.NONE.describe());
        }

        @Test
        @DisplayName("constructs Item, Sprite, and Custom icons and validates positive dimensions")
        void constructsAndValidatesIcons() {
            ToastIcon direct = ToastIcon.of(new ItemStackTemplate(Items.DIAMOND));
            assertTrue(direct.isPresent());
            assertEquals(ToastIcon.DEFAULT_SIZE, direct.width());
            assertEquals(ToastIcon.DEFAULT_SIZE, direct.height());
            assertTrue(direct.describe().startsWith("item("));

            ToastIcon byId = ToastIcon.byItemId("ENCHANTED_DIAMOND");
            assertEquals("item(ENCHANTED_DIAMOND)", byId.describe());

            Identifier logo = Identifier.fromNamespaceAndPath("bazaarutils", "logo");
            ToastIcon.Sprite sprite = ToastIcon.sprite(logo, 12, 14);
            assertEquals(12, sprite.width());
            assertEquals(14, sprite.height());
            assertEquals("sprite(bazaarutils:logo)", sprite.describe());

            ToastIcon.Custom custom = ToastIcon.custom("spark", 8, 8, (graphics, x, y, elapsed) -> {});
            assertEquals("custom(spark)", custom.describe());

            assertThrows(IllegalArgumentException.class, () -> ToastIcon.sprite(logo, 0, 16));
            assertThrows(IllegalArgumentException.class, () -> ToastIcon.sprite(logo, 16, -1));
            assertThrows(IllegalArgumentException.class, () -> ToastIcon.custom("bad", 0, 8, (graphics, x, y, elapsed) -> {}));
        }

        @Test
        @DisplayName("renders resolved ItemStack via fakeItem and skips missing ItemsRepo lookups")
        void rendersResolvedItemAndSkipsMissing() {
            GuiGraphicsExtractor graphics = Mockito.mock(GuiGraphicsExtractor.class);
            ToastIcon missing = ToastIcon.byItemId("MISSING_ITEM");
            missing.render(graphics, 8, 6, 0L);
            verify(graphics, never()).fakeItem(any(ItemStack.class), anyInt(), anyInt());

            itemsRepo.register("ENCHANTED_DIAMOND", new ItemStackTemplate(Items.DIAMOND));
            ToastIcon resolved = ToastIcon.byItemId("ENCHANTED_DIAMOND");
            resolved.render(graphics, 8, 6, 0L);

            ArgumentCaptor<ItemStack> stackCaptor = ArgumentCaptor.forClass(ItemStack.class);
            verify(graphics).fakeItem(stackCaptor.capture(), eq(8), eq(6));
            assertEquals(Items.DIAMOND, stackCaptor.getValue().getItem());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("ToastProgress & ToastTheme")
    class ProgressAndTheme {
        @ParameterizedTest(name = "{0} elapsed={2}/{3} -> frac={4}, color={5}")
        @CsvSource(delimiter = '|', value = {
                "NONE        | 0x00000000 | 100  | 1000.0 | 0.0  | 0x00000000 | none",
                "COUNTDOWN   | 0x00112233 | 0    | 5000.0 | 1.0  | 0xFF112233 | countdown",
                "COUNTDOWN   | 0x00112233 | 2500 | 5000.0 | 0.5  | 0xFF112233 | countdown",
                "COUNTDOWN   | 0x00112233 | 6000 | 5000.0 | 0.0  | 0xFF112233 | countdown",
                "COUNTDOWN   | 0x00112233 | 0    | 0.0    | 0.0  | 0xFF112233 | countdown",
                "ELAPSED     | 0x80112233 | 1000 | 4000.0 | 0.25 | 0x80112233 | elapsed",
                "ELAPSED     | 0x0055FF55 | 0    | -5.0   | 1.0  | 0xFF55FF55 | elapsed",
                "DETERMINATE | 0xFFFFAA00 | 0    | 1000.0 | 1.0  | 0xFFFFAA00 | 100%"
        })
        @DisplayName("samples fractions, promotes zero-alpha colors to opaque, and formats descriptions")
        void samplesProgressVariantsAndNormalizesColor(
                String kind,
                String hexColor,
                long elapsedMs,
                double durationMs,
                float expectedFraction,
                String expectedHexColor,
                String expectedDescription
        ) {
            int color = (int) Long.parseUnsignedLong(hexColor.substring(2), 16);
            int expectedColor = (int) Long.parseUnsignedLong(expectedHexColor.substring(2), 16);

            ToastProgress progress = switch (kind) {
                case "NONE" -> ToastProgress.none();
                case "COUNTDOWN" -> ToastProgress.countdown(color);
                case "ELAPSED" -> ToastProgress.elapsed(color);
                case "DETERMINATE" -> ToastProgress.determinate(1.5f, color);
                default -> throw new IllegalArgumentException(kind);
            };

            assertEquals(expectedColor, progress.barColor());
            assertEquals(expectedFraction, progress.sample(elapsedMs, durationMs), 1e-4f);
            assertEquals(expectedDescription, progress.describe());
            assertEquals(!"NONE".equals(kind), progress.isVisible());
        }

        @ParameterizedTest(name = "live({0}) -> {1}")
        @CsvSource(delimiter = '|', value = {
                "NaN      | 0.0",
                "Infinity | 0.0",
                "1.8      | 1.0",
                "-0.5     | 0.0",
                "0.4      | 0.4"
        })
        @DisplayName("clamps Live progress values and treats non-finite values as 0")
        void clampsLiveProgressValues(double rawValue, float expectedFraction) {
            ToastProgress live = ToastProgress.live("fill", () -> rawValue, 0xFFFFFF);
            assertEquals(expectedFraction, live.sample(0L, 1000.0), 1e-4f);
            assertEquals("live(fill)", live.describe());
        }

        @ParameterizedTest(name = "min={0}, max={1} -> throws")
        @CsvSource(delimiter = '|', value = {
                "0   | 100",
                "-10 | 100",
                "120 | 100"
        })
        @DisplayName("rejects invalid ToastTheme width bounds")
        void rejectsInvalidThemeWidthBounds(int minWidth, int maxWidth) {
            assertThrows(IllegalArgumentException.class, () -> ToastTheme.DEFAULT.withWidthRange(minWidth, maxWidth));
        }

        @ParameterizedTest(name = "{0} -> {1}")
        @CsvSource(delimiter = '|', nullValues = {"<null>"}, value = {
                "GREEN  | 0xFF55FF55",
                "RED    | 0xFFFF5555",
                "BOLD   | 0xFFABCDEF",
                "<null> | 0xFFABCDEF"
        })
        @DisplayName("resolves ChatFormatting colors to opaque ARGB with fallback")
        void resolvesArgbColors(ChatFormatting formatting, String expectedHex) {
            int expected = (int) Long.parseUnsignedLong(expectedHex.substring(2), 16);
            assertEquals(expected, ToastTheme.argbOf(formatting, 0xFFABCDEF));
        }

        @Test
        @DisplayName("supports immutable withers and describes sprite path")
        void supportsThemeWithers() {
            Identifier customBg = Identifier.fromNamespaceAndPath("bazaarutils", "toast/custom");
            ToastTheme custom = ToastTheme.DEFAULT
                    .withBackgroundSprite(customBg)
                    .withColors(0xFF111111, 0xFF222222)
                    .withWidthRange(80, 200);
            assertEquals("theme(toast/custom)", custom.describe());
            assertEquals(80, custom.minWidth());
            assertEquals(200, custom.maxWidth());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("ToastBanner pure lifecycle")
    class BannerLifecycle {
        @Test
        @DisplayName("expires according to display time multiplier and resets timer on in-place apply")
        void updatesTimerResetsOnApplyAndExpires() {
            ToastManager manager = Mockito.mock(ToastManager.class);
            Mockito.when(manager.getNotificationDisplayTimeMultiplier()).thenReturn(2.0);

            ToastCue initial = ToastCue.builder(Component.literal("Order Outbid"))
                    .body(Component.literal("Enchanted Diamond"))
                    .duration(Duration.ofSeconds(2))
                    .token("tok-1")
                    .build();
            ToastBanner banner = new ToastBanner(initial, null);

            assertTrue(banner.isActive());
            assertEquals(Toast.Visibility.SHOW, banner.getWantedVisibility());
            assertEquals("tok-1", banner.getToken());
            assertEquals(1, banner.occcupiedSlotCount());
            assertEquals(64.0f, banner.yPos(2));

            // Effective duration is 2000ms * 2.0 = 4000ms.
            banner.update(manager, 1000L);
            banner.update(manager, 4000L);
            assertTrue(banner.isActive());

            // In-place apply with resetTimer=true resets the elapsed clock on the next update.
            ToastCue updated = ToastCue.builder(Component.literal("Order Outbid (2)"))
                    .duration(Duration.ofSeconds(2))
                    .token("tok-1")
                    .build();
            assertTrue(banner.apply(updated, true));
            assertEquals("Order Outbid (2)", banner.holder().getTitle().getString());

            banner.update(manager, 4500L);
            assertTrue(banner.isActive());

            banner.update(manager, 8500L);
            assertFalse(banner.isActive());
            assertEquals(Toast.Visibility.HIDE, banner.getWantedVisibility());
            assertFalse(banner.apply(initial, true));
        }

        @Test
        @DisplayName("preserves elapsed deadline on apply(false) and updates playVanillaSound flag")
        void applyWithoutResetKeepsDeadlineAndUpdatesSoundFlag() {
            ToastManager manager = Mockito.mock(ToastManager.class);
            Mockito.when(manager.getNotificationDisplayTimeMultiplier()).thenReturn(1.0);

            ToastCue initial = ToastCue.builder(Component.literal("Initial"))
                    .duration(Duration.ofSeconds(2))
                    .playVanillaSound(true)
                    .token("keep")
                    .build();
            ToastBanner banner = new ToastBanner(initial, null);
            assertTrue(banner.playVanillaSound());

            banner.update(manager, 0L);
            banner.update(manager, 1500L);
            assertTrue(banner.isActive());

            ToastCue silentUpdate = ToastCue.builder(Component.literal("Updated"))
                    .duration(Duration.ofSeconds(2))
                    .playVanillaSound(false)
                    .token("keep")
                    .build();
            assertTrue(banner.apply(silentUpdate, false));
            assertFalse(banner.playVanillaSound());

            banner.update(manager, 2100L);
            assertFalse(banner.isActive());
        }

        @ParameterizedTest(name = "multiplier={0} at elapsed={1}ms -> active={2}")
        @CsvSource(delimiter = '|', value = {
                "0.0  | 0    | false",
                "NaN  | 1500 | true",
                "NaN  | 2100 | false",
                "-1.0 | 1500 | true",
                "-1.0 | 2100 | false"
        })
        @DisplayName("handles zero, NaN, and negative displayTimeMultiplier values")
        void handlesDisplayTimeMultiplierBoundaries(double multiplier, long elapsedMs, boolean expectedActive) {
            ToastManager manager = Mockito.mock(ToastManager.class);
            Mockito.when(manager.getNotificationDisplayTimeMultiplier()).thenReturn(multiplier);

            ToastBanner banner = new ToastBanner(
                    ToastCue.builder(Component.literal("Timed")).duration(Duration.ofSeconds(2)).build(),
                    null
            );
            banner.update(manager, 0L);
            if (elapsedMs > 0L) {
                banner.update(manager, elapsedMs);
            }

            assertEquals(expectedActive, banner.isActive());
        }

        @Test
        @DisplayName("transitions to hidden on dismiss and finished on onFinishedRendering")
        void dismissAndFinishedTransitionsBlockFurtherApplies() {
            ToastCue cue = ToastCue.of(Component.literal("Filled"), null);
            ToastBanner banner = new ToastBanner(cue, null);

            assertEquals(Toast.NO_TOKEN, banner.getToken());
            assertTrue(banner.isActive());

            banner.dismiss();
            assertFalse(banner.isActive());
            assertEquals(Toast.Visibility.HIDE, banner.getWantedVisibility());
            assertFalse(banner.apply(cue, false));

            banner.onFinishedRendering();
            assertFalse(banner.isActive());
            assertEquals(Toast.Visibility.HIDE, banner.getWantedVisibility());
        }
    }
}
