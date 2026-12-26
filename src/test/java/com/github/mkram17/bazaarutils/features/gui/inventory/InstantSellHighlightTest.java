package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.InventoryConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.data.SellableApiFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier.DebugTooltipFixture;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("InstantSellHighlight")
class InstantSellHighlightTest {
    private static final Set<BazaarScreenType> ALLOWED_SCREENS = Set.of(
            BazaarScreenType.MAIN_PAGE,
            BazaarScreenType.SEARCH_PAGE,
            BazaarScreenType.PRODUCTS_CATALOG_PAGE,
            BazaarScreenType.PRODUCT_PAGE);

    @RegisterExtension
    final InventoryConfigFixture config = InventoryConfigFixture.extension();

    @RegisterExtension
    final SellableApiFixture sellableApi = SellableApiFixture.extension();

    @RegisterExtension
    final DebugTooltipFixture debugTooltip = DebugTooltipFixture.extension();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    @DisplayName("follows config toggle, scopes to PLAYER_INVENTORY and HOTBAR, and matches INSTANT_SELL targets only")
    void followsConfigAndMatchesInstantSellTargetsOnly() {
        var modifier = new InstantSellHighlight();
        config.setInstantSellHighlightEnabled(true).setInstantSellHighlightColor(0xB2FFFF00);

        assertTrue(modifier.isEnabled());
        config.setInstantSellHighlightEnabled(false);
        assertFalse(modifier.isEnabled());

        assertEquals(
                EnumSet.of(
                        AbstractItemModifier.ModifierSource.PLAYER_INVENTORY,
                        AbstractItemModifier.ModifierSource.HOTBAR),
                modifier.getModifierSources());

        ItemStack instantSell = ItemInfoFixtures.itemStack("Instant Sell");
        ItemStack instantBuy = ItemInfoFixtures.itemStack("Instant Buy");
        ItemStack buyOrder = ItemInfoFixtures.itemStack("Buy Order");
        ItemStack sellOffer = ItemInfoFixtures.itemStack("Sell Offer");
        ItemStack unstamped = ItemInfoFixtures.itemStack("Unstamped");

        sellableApi.stampTarget(instantSell, TransactionType.INSTANT_SELL)
                .stampTarget(instantBuy, TransactionType.INSTANT_BUY)
                .stampTarget(buyOrder, TransactionType.BUY_ORDER)
                .stampTarget(sellOffer, TransactionType.SELL_OFFER);

        assertTrue(modifier.appliesTo(instantSell, null, null));
        assertFalse(modifier.appliesTo(instantBuy, null, null));
        assertFalse(modifier.appliesTo(buyOrder, null, null));
        assertFalse(modifier.appliesTo(sellOffer, null, null));
        assertFalse(modifier.appliesTo(unstamped, null, null));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(BazaarScreenType.class)
    @DisplayName("matches only the four sellable Bazaar screens")
    void matchesOnlySellableScreens(BazaarScreenType screenType) {
        var modifier = new InstantSellHighlight();
        Screen dummy = Mockito.mock(Screen.class, Mockito.withSettings().stubOnly());
        assertEquals(ALLOWED_SCREENS.contains(screenType), modifier.screenConstraints().matches(new ScreenContext(dummy, screenType)));
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(SlotHighlight.HighlightStyle.class)
    @DisplayName("routes highlight color to the configured channel")
    void routesHighlightColorByStyle(SlotHighlight.HighlightStyle style) {
        var modifier = new InstantSellHighlight();
        config.setInstantSellHighlightStyle(style).setInstantSellHighlightColor(0xAABBCCDD);
        ItemStack stack = ItemInfoFixtures.itemStack("Item");

        assertEquals(style == SlotHighlight.HighlightStyle.BACKGROUND ? Optional.of(0xAABBCCDD) : Optional.empty(),
                modifier.backgroundColor(stack, null));
        assertEquals(style == SlotHighlight.HighlightStyle.FOREGROUND ? Optional.of(0xAABBCCDD) : Optional.empty(),
                modifier.foregroundColor(stack, null));
        assertEquals(style == SlotHighlight.HighlightStyle.BORDER ? Optional.of(0xAABBCCDD) : Optional.empty(),
                modifier.borderColor(stack, null));
    }

    @Test
    @DisplayName("appends collapsed and Alt-expanded debug tooltips when tooltips/restrictions is enabled")
    void appendsDebugTooltipForInstantSellHighlight() {
        var modifier = new InstantSellHighlight();
        config.setInstantSellHighlightStyle(SlotHighlight.HighlightStyle.BACKGROUND);
        ItemStack instantSell = ItemInfoFixtures.itemStack("Instant Sell");
        ItemStack sellOffer = ItemInfoFixtures.itemStack("Sell Offer");
        ItemStack unstamped = ItemInfoFixtures.itemStack("Unstamped");
        sellableApi.stampTarget(instantSell, TransactionType.INSTANT_SELL)
                .stampTarget(sellOffer, TransactionType.SELL_OFFER);

        assertFalse(modifier.isDebugEnabled());
        assertTrue(modifier.appliesToDebug(instantSell, null, null));
        assertTrue(modifier.appliesToDebug(sellOffer, null, null));
        assertFalse(modifier.appliesToDebug(unstamped, null, null));

        debugTooltip.setRestrictionDebugEnabled(true).setAltDown(false);
        assertTrue(modifier.isDebugEnabled());

        List<Component> collapsed = new ArrayList<>(List.of(Component.literal("Instant Sell")));
        modifier.appendDebugTooltip(instantSell, collapsed, null, null);
        String collapsedText = String.join("\n", collapsed.stream().map(Component::getString).toList());
        assertTrue(collapsedText.contains("Instant Sell Highlight: matched"), collapsedText);
        assertFalse(collapsedText.contains("Target:"), collapsedText);

        debugTooltip.setAltDown(true);
        List<Component> expanded = new ArrayList<>(List.of(Component.literal("Sell Offer")));
        modifier.appendDebugTooltip(sellOffer, expanded, null, null);
        String expandedText = String.join("\n", expanded.stream().map(Component::getString).toList());
        assertTrue(expandedText.contains("Instant Sell Highlight: clear"), expandedText);
        assertTrue(expandedText.contains("Target: Order Sell"), expandedText);
        assertTrue(expandedText.contains("Style: BACKGROUND"), expandedText);
    }
}
