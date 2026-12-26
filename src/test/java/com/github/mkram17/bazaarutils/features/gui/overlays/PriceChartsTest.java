package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsTestBridge;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.OverlaysConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientReflection;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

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
    final OverlaysConfigFixture config = OverlaysConfigFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private Minecraft client;
    private Gui gui;
    private AtomicInteger productLookupCalls;
    private PriceCharts priceCharts;

    private MockedStatic<Minecraft> minecraftMock;
    private MockedStatic<ProductInfo> productInfoMock;

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @BeforeEach
    void setUp() {
        BazaarConversionsTestBridge.seedDefaults(Map.of("MITHRIL", "Mithril"));
        config.setPriceChartsEnabled(true).setPriceChartsShowOutsideBazaar(true);

        client = mock(Minecraft.class, Mockito.withSettings().stubOnly());
        gui = mock(Gui.class);
        MinecraftClientReflection.setClientGui(client, gui);

        minecraftMock = Mockito.mockStatic(Minecraft.class);
        minecraftMock.when(Minecraft::getInstance).thenReturn(client);

        productLookupCalls = new AtomicInteger();
        productInfoMock = Mockito.mockStatic(ProductInfo.class);
        productInfoMock.when(() -> ProductInfo.fromItemStack(any(ItemStack.class))).thenAnswer(invocation -> {
            productLookupCalls.incrementAndGet();
            ItemStack stack = invocation.getArgument(0, ItemStack.class);
            String name = stack.getHoverName().getString();
            return ProductInfo.fromDisplayName(name);
        });
        productInfoMock.when(() -> ProductInfo.fromDisplayName(any(String.class))).thenCallRealMethod();

        priceCharts = new PriceCharts();
    }

    @AfterEach
    void tearDown() {
        if (productInfoMock != null) {
            productInfoMock.close();
            productInfoMock = null;
        }
        if (minecraftMock != null) {
            minecraftMock.close();
            minecraftMock = null;
        }
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Cache deduplication and BazaarConversions invalidation")
    class CacheDeduplicationAndConversionsInvalidation {
        @Test
        @DisplayName("resolves ProductInfo once across appliesTo, modifyLore, and onClick, and negative-caches non-Bazaar items")
        void deduplicatesAndNegativeCachesProductLookups() {
            when(client.hasShiftDown()).thenReturn(true);
            when(client.hasControlDown()).thenReturn(true);

            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");
            assertTrue(priceCharts.appliesTo(mithril, null, null));
            assertEquals(Result.HANDLED, priceCharts.modifyLore(mithril, new ArrayList<>(List.of(Component.literal("Mithril"))), null, null, null));
            assertEquals(Result.CONSUMED, priceCharts.onClick(mithril, 0, null, null));
            assertEquals(1, productLookupCalls.get());

            productLookupCalls.set(0);
            ItemStack unknown = ItemInfoFixtures.itemStack("New Relic");
            assertFalse(priceCharts.appliesTo(unknown, null, null));
            assertEquals(Result.UNMODIFIED, priceCharts.modifyLore(unknown, new ArrayList<>(List.of(Component.literal("New Relic"))), null, null, null));
            assertEquals(Result.UNMODIFIED, priceCharts.onClick(unknown, 0, null, null));
            assertEquals(1, productLookupCalls.get());

            // Reloading BazaarConversions bumps its generation and invalidates PriceCharts' negative cache.
            BazaarConversionsTestBridge.seedDefaults(Map.of("NEW_RELIC", "New Relic"));
            assertTrue(priceCharts.appliesTo(unknown, null, null));
            assertEquals(2, productLookupCalls.get());
        }
    }

    @Nested
    @DisplayName("Toggle, screen, and source constraints")
    class ToggleScreenAndSourceConstraints {
        @Test
        @DisplayName("follows OverlaysConfig toggles and excludes EQUIPMENT source")
        void respectsConfigTogglesAndSources() {
            assertTrue(priceCharts.isEnabled());
            config.setPriceChartsEnabled(false);
            assertFalse(priceCharts.isEnabled());

            assertEquals(
                    EnumSet.of(
                            AbstractItemModifier.ModifierSource.CONTAINER,
                            AbstractItemModifier.ModifierSource.PLAYER_INVENTORY,
                            AbstractItemModifier.ModifierSource.HOTBAR),
                    priceCharts.getModifierSources());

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
        @ParameterizedTest(name = "shift={0}, ctrl={1} -> opens={2}")
        @CsvSource(delimiter = '|', value = {
                "false | false | false",
                "true  | false | false",
                "false | true  | false",
                "true  | true  | true"
        })
        @DisplayName("opens ConfirmLinkScreen only when both Shift and Ctrl are held on a Bazaar item")
        void opensConfirmLinkScreenOnlyOnShiftCtrl(boolean shiftDown, boolean ctrlDown, boolean expectedOpen) {
            when(client.hasShiftDown()).thenReturn(shiftDown);
            when(client.hasControlDown()).thenReturn(ctrlDown);
            ItemStack mithril = ItemInfoFixtures.itemStack("Mithril");

            Result result = priceCharts.onClick(mithril, 0, null, null);

            if (expectedOpen) {
                assertEquals(Result.CONSUMED, result);
                ArgumentCaptor<Screen> captor = ArgumentCaptor.forClass(Screen.class);
                verify(gui).setScreen(captor.capture());
                ConfirmLinkScreen confirm = assertInstanceOf(ConfirmLinkScreen.class, captor.getValue());
                String url = readConfirmLinkUrl(confirm);
                assertEquals("https://skyblock.finance/items/MITHRIL", url);
            } else {
                assertEquals(Result.UNMODIFIED, result);
                verify(gui, never()).setScreen(any());
            }
        }

        private static String readConfirmLinkUrl(ConfirmLinkScreen screen) {
            try {
                var field = ConfirmLinkScreen.class.getDeclaredField("url");
                field.setAccessible(true);
                return (String) field.get(screen);
            } catch (ReflectiveOperationException exception) {
                throw new IllegalStateException("Failed to inspect ConfirmLinkScreen.url", exception);
            }
        }
    }
}
