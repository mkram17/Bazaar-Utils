package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.conversions.BazaarConversionsFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.ProductInfoFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@Tag("unit")
@DisplayName("PriceCharts")
class PriceChartsTest {
    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @RegisterExtension
    final BazaarConversionsFixture conversions = BazaarConversionsFixture.extension();

    @RegisterExtension
    final ProductInfoFixture productInfo = ProductInfoFixture.extension();

    private Gui gui;
    private PriceCharts priceCharts;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        conversions.seedDefaults(Map.of("MITHRIL", "Mithril"));
        productInfo.register("MITHRIL", "Mithril").delegateItemStackToDisplayName();
        config.setPriceChartsEnabled(true).setPriceChartsShowOutsideBazaar(true);

        gui = mock(Gui.class);
        minecraft.withGui(gui);

        priceCharts = new PriceCharts();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Cache deduplication and BazaarConversions invalidation")
    class CacheDeduplicationAndConversionsInvalidation {
        @Test
        @DisplayName("resolves ProductInfo once across appliesTo, modifyLore, and onClick, and negative-caches non-Bazaar items")
        void deduplicatesAndNegativeCachesProductLookups() {
            when(minecraft.client().hasControlDown()).thenReturn(true);

            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            assertTrue(priceCharts.appliesTo(mithril, null, null));
            assertEquals(Result.HANDLED, priceCharts.modifyLore(mithril, new ArrayList<>(List.of(Component.literal("Mithril"))), null, null, null));
            assertEquals(Result.CONSUMED, priceCharts.onClick(mithril, preAction(mithril, ContainerAction.SHIFT_LEFT)));
            assertEquals(1, productInfo.stackLookupCount());

            productInfo.resetStackLookupCount();
            ItemStack unknown = ItemInfoFixtures.itemStack("New Relic");
            assertFalse(priceCharts.appliesTo(unknown, null, null));
            assertEquals(Result.UNMODIFIED, priceCharts.modifyLore(unknown, new ArrayList<>(List.of(Component.literal("New Relic"))), null, null, null));
            assertEquals(Result.UNMODIFIED, priceCharts.onClick(unknown, preAction(unknown, ContainerAction.SHIFT_LEFT)));
            assertEquals(1, productInfo.stackLookupCount());

            // Reloading BazaarConversions bumps its generation and invalidates PriceCharts' negative cache.
            conversions.seedDefaults(Map.of("NEW_RELIC", "New Relic"));
            productInfo.register("NEW_RELIC", "New Relic");
            assertTrue(priceCharts.appliesTo(unknown, null, null));
            assertEquals(2, productInfo.stackLookupCount());
        }
    }

    @Nested
    @DisplayName("Toggle, screen, and source constraints")
    class ToggleScreenAndSourceConstraints {
        @Test
        @DisplayName("follows InventoryConfig toggles and excludes PLAYER_ARMOR, OUTSIDE, and BORDER zones")
        void respectsConfigTogglesAndSources() {
            assertTrue(priceCharts.isEnabled());
            config.setPriceChartsEnabled(false);
            assertFalse(priceCharts.isEnabled());

            assertEquals(
                    EnumSet.of(
                            SlotZone.TOP_CONTAINER,
                            SlotZone.PLAYER_MAIN,
                            SlotZone.PLAYER_HOTBAR,
                            SlotZone.PLAYER_OFFHAND),
                    priceCharts.getSlotZones());

            Screen dummy = mock(Screen.class, Mockito.withSettings().stubOnly());
            ScreenContext nonBazaar = new ScreenContext(dummy, null);
            ScreenContext bazaar = new ScreenContext(dummy, BazaarScreenType.MAIN_PAGE);

            config.setPriceChartsShowOutsideBazaar(true);
            assertTrue(priceCharts.appliesToScreen(null));
            assertTrue(priceCharts.appliesToScreen(nonBazaar));
            assertTrue(priceCharts.appliesToScreen(bazaar));

            config.setPriceChartsShowOutsideBazaar(false);
            assertFalse(priceCharts.appliesToScreen(null));
            assertFalse(priceCharts.appliesToScreen(nonBazaar));
            assertTrue(priceCharts.appliesToScreen(bazaar));
        }
    }

    @Nested
    @DisplayName("Lore formatting")
    class LoreFormatting {
        @ParameterizedTest(name = "indicator={0}")
        @EnumSource(ModifyIndicator.class)
        @DisplayName("appends hint and prefixes AT_MODIFICATION indicator only on attribution line")
        void formatsLorePerModifyIndicator(ModifyIndicator indicator) {
            debugTooltip.setModifyIndicator(indicator);
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            List<Component> lore = new ArrayList<>(List.of(Component.literal("Mithril"), Component.literal("Body")));

            assertEquals(Result.HANDLED, priceCharts.modifyLore(mithril, lore, null, null, null));
            assertEquals(List.of("Mithril", "Body", "", "CTRL+SHIFT click for price charts & other info",
                    (indicator == ModifyIndicator.AT_MODIFICATION ? "₿ " : "") + "Powered by skyblock.finance"),
                    lore.stream().map(Component::getString).toList());
        }
    }

    @Nested
    @DisplayName("onClick link confirmation")
    class OnClickLinkConfirmation {
        @ParameterizedTest(name = "{0}")
        @MethodSource("clickCases")
        @DisplayName("opens ConfirmLinkScreen only on SHIFT_LEFT or SHIFT_RIGHT with Ctrl held on a Bazaar item")
        void opensConfirmLinkScreenOnlyOnShiftClickWithCtrl(ClickCase testCase) {
            when(minecraft.client().hasControlDown()).thenReturn(testCase.ctrlDown());
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");

            Result result = priceCharts.onClick(mithril, preAction(mithril, testCase.action()));

            if (testCase.expectedOpen()) {
                assertEquals(Result.CONSUMED, result);
                ArgumentCaptor<Screen> captor = ArgumentCaptor.forClass(Screen.class);
                verify(gui).setScreen(captor.capture());
                assertInstanceOf(ConfirmLinkScreen.class, captor.getValue());
            } else {
                assertEquals(Result.UNMODIFIED, result);
                verify(gui, never()).setScreen(any());
            }
        }

        static Stream<ClickCase> clickCases() {
            return Stream.of(
                    new ClickCase("LEFT without Ctrl", ContainerAction.LEFT, false, false),
                    new ClickCase("LEFT with Ctrl", ContainerAction.LEFT, true, false),
                    new ClickCase("RIGHT with Ctrl", ContainerAction.RIGHT, true, false),
                    new ClickCase("SHIFT_LEFT without Ctrl", ContainerAction.SHIFT_LEFT, false, false),
                    new ClickCase("SHIFT_RIGHT without Ctrl", ContainerAction.SHIFT_RIGHT, false, false),
                    new ClickCase("SHIFT_LEFT with Ctrl", ContainerAction.SHIFT_LEFT, true, true),
                    new ClickCase("SHIFT_RIGHT with Ctrl", ContainerAction.SHIFT_RIGHT, true, true),
                    new ClickCase("DROP_ONE with Ctrl", ContainerAction.DROP_ONE, true, false),
                    new ClickCase("SWAP_OFFHAND with Ctrl", ContainerAction.SWAP_OFFHAND, true, false));
        }

        record ClickCase(String label, ContainerAction action, boolean ctrlDown, boolean expectedOpen) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ContainerActionEvent.Pre preAction(ItemStack stack, ContainerAction action) {
        StubContainer container = StubContainer.chest(3).put(0, stack);
        ContainerScreen screen = container.asContainerScreen();
        ScreenContext context = new ScreenContext(screen, BazaarScreenType.MAIN_PAGE);
        Slot slot = container.slot(screen, 0);

        return container.action(slot).screen(screen).context(context).click(action).pre();
    }
}
