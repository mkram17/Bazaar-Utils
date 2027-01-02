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
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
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
import java.util.stream.Stream;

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
                ActivityFixtures.buyOrder("DIAMOND").price(10.0).amount(100).placedAt(todayMs).buildBuy(),
                ActivityFixtures.sellOffer("GOLD_INGOT").price(5.0).amount(200).selfInCoop().placedAt(todayMs).buildSell(),
                ActivityFixtures.buyOrder("EMERALD").price(1_000.0).amount(100).coopPeer("Peer").placedAt(todayMs).buildBuy(),
                ActivityFixtures.buyOrder("COAL").unknownPrice().amount(100).placedAt(todayMs).buildBuy(),
                ActivityFixtures.instantBuy("HYPERION", 5_000_000_000.0, 1, todayMs),
                ActivityFixtures.instantSell("WHEAT", 987.5, TaxRate.ofPercent(1.25), 100, todayMs)
        ));

        assertEquals(1_000.0 + 1_000.0 + Integer.MAX_VALUE + 1_000.0, total, 0.01);
        assertEquals(0.0, BazaarLimitsVisualizer.DAILY_LIMIT_FOLD.apply(List.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("boundaryCases")
    @Tag("unit")
    @DisplayName("LimitSnapshot reports threshold, remaining coins, urgency color, and formatted duration at boundaries")
    void limitSnapshotReportsBoundaryThresholdsAndUrgencyColors(BoundaryCase testCase) {
        var snapshot = new BazaarLimitsVisualizer.LimitSnapshot(
                testCase.usedCoins(),
                BazaarLimitsVisualizer.COIN_LIMIT,
                Duration.ofHours(testCase.hours()).plusMinutes(testCase.minutes())
        );

        assertEquals(testCase.expectedAtLimit(), snapshot.isAtLimit());
        assertEquals(testCase.expectedRemaining(), snapshot.remainingCoins(), 0.01);
        assertEquals(testCase.expectedLimitColor(), snapshot.limitColor());
        assertEquals(testCase.expectedUrgencyColor(), snapshot.resetUrgencyColor());
        assertEquals(testCase.expectedFormatted(), snapshot.formattedTimeUntilReset());
    }

    static Stream<BoundaryCase> boundaryCases() {
        return Stream.of(
                new BoundaryCase("below limit, >10h", 1_000.0, 12, 5, false, 14_999_999_000.0, ChatFormatting.GREEN, ChatFormatting.GRAY, "12h 5m"),
                new BoundaryCase("below limit, exactly 10h", 1_000.0, 10, 0, false, 14_999_999_000.0, ChatFormatting.GREEN, ChatFormatting.GRAY, "10h 0m"),
                new BoundaryCase("near limit, 9h59m", 14_999_999_000.0, 9, 59, false, 1_000.0, ChatFormatting.GREEN, ChatFormatting.YELLOW, "9h 59m"),
                new BoundaryCase("near limit, 1h", 14_999_999_000.0, 1, 0, false, 1_000.0, ChatFormatting.GREEN, ChatFormatting.YELLOW, "1h 0m"),
                new BoundaryCase("at limit, 59m", 15_000_000_000.0, 0, 59, true, 0.0, ChatFormatting.RED, ChatFormatting.RED, "0h 59m"),
                new BoundaryCase("over limit, 0m", 16_000_000_000.0, 0, 0, true, 0.0, ChatFormatting.RED, ChatFormatting.RED, "0h 0m")
        );
    }

    record BoundaryCase(
            String label,
            double usedCoins,
            long hours,
            long minutes,
            boolean expectedAtLimit,
            double expectedRemaining,
            ChatFormatting expectedLimitColor,
            ChatFormatting expectedUrgencyColor,
            String expectedFormatted
    ) {
        @Override
        public String toString() {
            return label;
        }
    }

    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("Snapshot")
    class SnapshotTests {
        private final MutableClock clock = MutableClock.at(FIXED_INSTANT);

        @Order(1)
        @RegisterExtension
        final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

        @Order(2)
        @RegisterExtension
        final InMemoryActivityStore activityStore = InMemoryActivityStore.extension(clock, Duration.ofDays(14));

        @Test
        @DisplayName("snapshot folds only current-day activity and handles null profile")
        void snapshotFoldsOnlyCurrentDayActivityAndHandlesNullProfile() {
            long todayStartMs = TimeUtil.lastBazaarLimitReset(FIXED_INSTANT).toInstant().toEpochMilli();
            long todayMs = todayStartMs + 60_000L;
            long yesterdayMs = todayStartMs - 60_000L;
            clock.set(Instant.ofEpochMilli(todayMs + 1_000L));

            ProfileKey profile = RequestFixtures.profile("Tomato");
            activityStore.seed(
                    profile,
                    ActivityFixtures.buyOrder("DIAMOND").price(10.0).amount(100).placedAt(todayMs).buildBuy(),
                    ActivityFixtures.instantBuy("IRON_INGOT", 999_999.0, 10, yesterdayMs)
            );

            BazaarLimitsVisualizer visualizer = new BazaarLimitsVisualizer(
                    CompatFixtures.registry(List.of(), Map.of()), clock);
            ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);

            assertEquals(1_000.0, visualizer.snapshot(profile, now).usedCoins(), 0.01);
            assertEquals(0.0, visualizer.snapshot(null, now).usedCoins(), 0.01);

            ZonedDateTime nextDay = TimeUtil.getNextBazaarLimitReset(now.toInstant()).plusMinutes(5);
            assertEquals(0.0, visualizer.snapshot(profile, nextDay).usedCoins(), 0.01);
        }

        @Test
        @DisplayName("snapshot clamps negative time-until-reset durations to zero")
        void snapshotClampsNegativeDurationToZero() {
            clock.set(FIXED_INSTANT);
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
    }

    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("CreateWidgets")
    class CreateWidgetsTests {
        private final MutableClock clock = MutableClock.at(FIXED_INSTANT);

        @Order(1)
        @RegisterExtension
        final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

        @Order(2)
        @RegisterExtension
        final TestEventBusFixture eventBus = TestEventBusFixture.extension();

        @Order(3)
        @RegisterExtension
        final OverlaysConfigFixture overlays = OverlaysConfigFixture.extension();

        @Order(4)
        @RegisterExtension
        final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

        @Test
        @DisplayName("createWidgets returns empty when disabled or screen dimensions are absent")
        void createWidgetsReturnsEmptyWhenDisabledOrDimensionsAbsent() {
            try (MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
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
            UUID playerId = UUID.fromString("00000000-0000-0000-0000-000000000001");
            try (MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
                    WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraft.withGameProfile(() -> playerId, () -> "TestPlayer");
                overlays.setBazaarLimitsVisualizerEnabled(true);
                widgetManager.when(() -> WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE))
                        .thenReturn(Optional.of(new WidgetManager.ScreenWidgetDimensions(100, 120, 176)));

                CompatRegistry emptyCompat = CompatFixtures.registry(List.of(), Map.of());
                List<? extends AbstractWidget> defaultWidgets = new BazaarLimitsVisualizer(emptyCompat, clock).createWidgets();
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
                List<? extends AbstractWidget> compatWidgets = new BazaarLimitsVisualizer(activeCompat, clock).createWidgets();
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
                List<? extends AbstractWidget> multiWidgets = new BazaarLimitsVisualizer(multiCompat, clock).createWidgets();
                assertEquals(2, multiWidgets.size());
                assertEquals(120 - 30 - 20, multiWidgets.getFirst().getY());
            }
        }
    }
}
