package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.core.compat.CompatEntry;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.OverlaysConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.core.compat.CompatFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.activity.ActivityFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryActivityStore;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("BazaarLimitsVisualizer")
class BazaarLimitsVisualizerTest {
    private static final Instant FIXED_INSTANT = Instant.parse("2026-06-15T12:00:00Z");

    @Test
    @Tag("unit")
    @DisplayName("DAILY_LIMIT_FOLD counts personal orders and gross instant deals with exclusions and cap")
    void dailyLimitFoldCountsPersonalOrdersAndGrossInstantDealsWhileExclusionsAndCapApply() {
        long todayMs = FIXED_INSTANT.toEpochMilli();

        double total = BazaarLimitsVisualizer.DAILY_LIMIT_FOLD.apply(List.of(
                // Personal buy order: 100 * 10 = 1,000
                ActivityFixtures.buyOrder("DIAMOND").price(10.0).amount(100).placedAt(todayMs).buildBuy(),
                // Self-in-coop sell offer: 200 * 5 = 1,000
                ActivityFixtures.sellOffer("GOLD_INGOT").price(5.0).amount(200).selfInCoop().placedAt(todayMs).buildSell(),
                // Co-op peer order: excluded (0)
                ActivityFixtures.buyOrder("EMERALD").price(1_000.0).amount(100).coopPeer("Peer").placedAt(todayMs).buildBuy(),
                // Unknown-price order: safely skipped (0)
                ActivityFixtures.buyOrder("COAL").unknownPrice().amount(100).placedAt(todayMs).buildBuy(),
                // Oversized instant buy: capped at Integer.MAX_VALUE
                ActivityFixtures.instantBuy("HYPERION", 5_000_000_000.0, 1, todayMs),
                // Instant sell: uses gross coins (987.5 / (1 - 0.0125) = 1,000.0)
                ActivityFixtures.instantSell("WHEAT", 987.5, TaxRate.ofPercent(1.25), 100, todayMs)
        ));

        assertEquals(1_000.0 + 1_000.0 + Integer.MAX_VALUE + 1_000.0, total, 0.01);
        assertEquals(0.0, BazaarLimitsVisualizer.DAILY_LIMIT_FOLD.apply(List.of()));
    }

    @ParameterizedTest(name = "used={0}, {1}h {2}m -> atLimit={3}, limit={5}, urgency={6}")
    @CsvSource({
            "1000.0,        12,  5, false, 14999999000.0, GREEN, GRAY,   12h 5m",
            "1000.0,        10,  0, false, 14999999000.0, GREEN, GRAY,   10h 0m",
            "14999999000.0,  9, 59, false,        1000.0, GREEN, YELLOW, 9h 59m",
            "14999999000.0,  1,  0, false,        1000.0, GREEN, YELLOW, 1h 0m",
            "15000000000.0,  0, 59, true,            0.0, RED,   RED,    0h 59m",
            "16000000000.0,  0,  0, true,            0.0, RED,   RED,    0h 0m"
    })
    @Tag("unit")
    @DisplayName("LimitSnapshot reports threshold, remaining coins, urgency color, and formatted duration at boundaries")
    void limitSnapshotReportsBoundaryThresholdsAndUrgencyColors(
            double usedCoins,
            long hours,
            long minutes,
            boolean expectedAtLimit,
            double expectedRemaining,
            ChatFormatting expectedLimitColor,
            ChatFormatting expectedUrgencyColor,
            String expectedFormatted
    ) {
        var snapshot = new BazaarLimitsVisualizer.LimitSnapshot(
                usedCoins,
                BazaarLimitsVisualizer.COIN_LIMIT,
                Duration.ofHours(hours).plusMinutes(minutes)
        );

        assertEquals(expectedAtLimit, snapshot.isAtLimit());
        assertEquals(expectedRemaining, snapshot.remainingCoins(), 0.01);
        assertEquals(expectedLimitColor, snapshot.limitColor());
        assertEquals(expectedUrgencyColor, snapshot.resetUrgencyColor());
        assertEquals(expectedFormatted, snapshot.formattedTimeUntilReset());
    }

    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("snapshot and createWidgets")
    class CreateWidgetsCompatClearance {
        @Test
        @DisplayName("snapshot folds only current-day activity and handles null profile")
        void snapshotFoldsOnlyCurrentDayActivityAndHandlesNullProfile() {
            long todayStartMs = TimeUtil.lastBazaarLimitReset().toInstant().toEpochMilli();
            long todayMs = todayStartMs + 60_000L;
            long yesterdayMs = todayStartMs - 60_000L;
            MutableClock clock = MutableClock.at(Instant.ofEpochMilli(todayMs + 1_000L));

            try (FabricRuntimeFixture _ = new FabricRuntimeFixture();
                 InMemoryActivityStore activityStore = new InMemoryActivityStore(clock, Duration.ofDays(14))) {
                ProfileKey profile = RequestFixtures.profile("Tomato");
                activityStore.seed(
                        profile,
                        ActivityFixtures.buyOrder("DIAMOND").price(10.0).amount(100).placedAt(todayMs).buildBuy(),
                        ActivityFixtures.instantBuy("IRON_INGOT", 999_999.0, 10, yesterdayMs)
                );

                BazaarLimitsVisualizer visualizer = new BazaarLimitsVisualizer(
                        CompatFixtures.registry(List.of(), Map.of()), clock);
                ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

                var snapshot = visualizer.snapshot(profile, now);
                assertEquals(1_000.0, snapshot.usedCoins(), 0.01);

                var nullProfileSnapshot = visualizer.snapshot(null, now);
                assertEquals(0.0, nullProfileSnapshot.usedCoins(), 0.01);

                // Advancing `now` past the next reset excludes the previous market day's activity.
                ZonedDateTime nextDay = TimeUtil.getNextBazaarLimitReset(now.toInstant()).plusMinutes(5);
                var nextDaySnapshot = visualizer.snapshot(profile, nextDay);
                assertEquals(0.0, nextDaySnapshot.usedCoins(), 0.01);
            }
        }

        @Test
        @DisplayName("snapshot clamps negative time-until-reset durations to zero")
        void snapshotClampsNegativeDurationToZero() {
            MutableClock clock = MutableClock.at(FIXED_INSTANT);
            ZonedDateTime now = ZonedDateTime.ofInstant(FIXED_INSTANT, ZoneOffset.UTC);

            try (MockedStatic<TimeUtil> timeUtil = Mockito.mockStatic(TimeUtil.class)) {
                timeUtil.when(() -> TimeUtil.getNextBazaarLimitReset(FIXED_INSTANT))
                        .thenReturn(now.minusMinutes(5));

                BazaarLimitsVisualizer visualizer = new BazaarLimitsVisualizer(
                        CompatFixtures.registry(List.of(), Map.of()), clock);

                var snapshot = visualizer.snapshot(null, now);
                assertEquals(Duration.ZERO, snapshot.timeUntilReset());
                assertEquals("0h 0m", snapshot.formattedTimeUntilReset());
                assertEquals(ChatFormatting.RED, snapshot.resetUrgencyColor());
            }
        }

        @Test
        @DisplayName("createWidgets returns empty when disabled or screen dimensions are absent")
        void createWidgetsReturnsEmptyWhenDisabledOrDimensionsAbsent() {
            MutableClock clock = MutableClock.at(FIXED_INSTANT);
            try (FabricRuntimeFixture _ = new FabricRuntimeFixture();
                 TestEventBusFixture _ = new TestEventBusFixture();
                 OverlaysConfigFixture overlays = new OverlaysConfigFixture();
                 MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
                         WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                BazaarLimitsVisualizer visualizer = new BazaarLimitsVisualizer(
                        CompatFixtures.registry(List.of(), Map.of()), clock);

                overlays.setBazaarLimitsVisualizerEnabled(false);
                assertTrue(visualizer.createWidgets().isEmpty());

                overlays.setBazaarLimitsVisualizerEnabled(true);
                widgetManager.when(() -> WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE))
                        .thenReturn(Optional.empty());
                assertTrue(visualizer.createWidgets().isEmpty());
            }
        }

        @Test
        @DisplayName("createWidgets applies default clearance or max active ContainerTopClearanceCompat")
        void bazaarLimitsVisualizerUsesDefaultClearanceOrActiveCompat() {
            MutableClock clock = MutableClock.at(FIXED_INSTANT);
            UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000001");
            try (FabricRuntimeFixture _ = new FabricRuntimeFixture();
                 TestEventBusFixture _ = new TestEventBusFixture();
                 OverlaysConfigFixture overlays = new OverlaysConfigFixture();
                 MinecraftClientFixture minecraft = new MinecraftClientFixture();
                 MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
                         WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraft.withGameProfile(() -> playerId, () -> "TestPlayer");
                overlays.setBazaarLimitsVisualizerEnabled(true);
                widgetManager.when(() -> WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE))
                        .thenReturn(Optional.of(new WidgetManager.ScreenWidgetDimensions(100, 120, 176)));

                CompatRegistry emptyCompat = CompatFixtures.registry(List.of(), Map.of());
                BazaarLimitsVisualizer defaultVisualizer = new BazaarLimitsVisualizer(emptyCompat, clock);
                List<? extends AbstractWidget> defaultWidgets = defaultVisualizer.createWidgets();
                assertEquals(2, defaultWidgets.size());
                assertEquals(120 - ContainerTopClearanceCompat.DEFAULT_CLEARANCE_PX - 20, defaultWidgets.getFirst().getY());

                CompatEntry<ContainerTopClearanceCompat> compatEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("skyblocker")
                        .implName("SkyblockerClearance")
                        .returning(() -> 18)
                        .build();
                CompatRegistry activeCompat = CompatFixtures.registry(
                        List.of(compatEntry),
                        Map.of("skyblocker", CompatFixtures.version("6.0.0"))
                );
                BazaarLimitsVisualizer compatVisualizer = new BazaarLimitsVisualizer(activeCompat, clock);
                List<? extends AbstractWidget> compatWidgets = compatVisualizer.createWidgets();
                assertEquals(2, compatWidgets.size());
                assertEquals(120 - 18 - 20, compatWidgets.getFirst().getY());

                CompatEntry<ContainerTopClearanceCompat> tallerCompatEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("other_hud")
                        .priority(10)
                        .implName("OtherHudClearance")
                        .returning(() -> 30)
                        .build();
                CompatRegistry multiCompat = CompatFixtures.registry(
                        List.of(compatEntry, tallerCompatEntry),
                        Map.of(
                                "skyblocker", CompatFixtures.version("6.0.0"),
                                "other_hud", CompatFixtures.version("1.0.0")
                        )
                );
                BazaarLimitsVisualizer multiVisualizer = new BazaarLimitsVisualizer(multiCompat, clock);
                List<? extends AbstractWidget> multiWidgets = multiVisualizer.createWidgets();
                assertEquals(2, multiWidgets.size());
                assertEquals(120 - 30 - 20, multiWidgets.getFirst().getY());
            }
        }
    }
}
