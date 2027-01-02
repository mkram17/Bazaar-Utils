package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.core.compat.CompatEntry;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.OverlaysConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.core.compat.CompatFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;

import net.minecraft.client.gui.components.AbstractWidget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("BazaarLimitsVisualizer")
class BazaarLimitsVisualizerTest {
    @Nested
    @Tag("integration")
    @Tag("headless-runtime")
    @DisplayName("createWidgets")
    class CreateWidgetsCompatClearance {
        @Test
        @DisplayName("createWidgets returns empty when disabled or screen dimensions are absent")
        void createWidgetsReturnsEmptyWhenDisabledOrDimensionsAbsent() {
            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 OverlaysConfigFixture overlays = new OverlaysConfigFixture();
                 MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
                         WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                BazaarLimitsVisualizer visualizer = new BazaarLimitsVisualizer(
                        CompatFixtures.registry(List.of(), Map.of()));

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
            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 OverlaysConfigFixture overlays = new OverlaysConfigFixture();
                 MinecraftClientFixture minecraft = new MinecraftClientFixture();
                 MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(
                         WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraft.withGameProfile(() -> playerId, () -> "TestPlayer");
                overlays.setBazaarLimitsVisualizerEnabled(true);
                widgetManager.when(() -> WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE))
                        .thenReturn(Optional.of(new WidgetManager.ScreenWidgetDimensions(100, 120, 176)));

                CompatRegistry emptyCompat = CompatFixtures.registry(List.of(), Map.of());
                BazaarLimitsVisualizer defaultVisualizer = new BazaarLimitsVisualizer(emptyCompat);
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
                BazaarLimitsVisualizer compatVisualizer = new BazaarLimitsVisualizer(activeCompat);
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
                BazaarLimitsVisualizer multiVisualizer = new BazaarLimitsVisualizer(multiCompat);
                List<? extends AbstractWidget> multiWidgets = multiVisualizer.createWidgets();
                assertEquals(2, multiWidgets.size());
                assertEquals(120 - 30 - 20, multiWidgets.getFirst().getY());
            }
        }
    }
}
