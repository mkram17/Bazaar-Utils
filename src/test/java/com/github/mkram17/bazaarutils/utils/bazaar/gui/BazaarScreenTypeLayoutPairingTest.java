package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.ConfirmableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderConfirmLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderOptionsLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SignTriggerLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.SellOfferLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ContainerLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ScreenLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotSpec;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BazaarScreenTypeLayoutPairingTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void everyConcreteScreenHasUniqueOneToOneLayoutAndNoEagerScreensAreRegistered() {
        List<BazaarScreenType> concrete = Arrays.stream(BazaarScreenType.values())
                .filter(type -> !type.isEager())
                .toList();
        assertEquals(28, concrete.size(), "Expected 21 container + 7 sign concrete BazaarScreenTypes");

        Screen dummyScreen = mock(Screen.class);
        for (BazaarScreenType type : concrete) {
            ScreenLayout<BazaarScreenType> layout = type.layout().orElse(null);
            assertNotNull(layout, "Missing ScreenLayout for " + type);
            assertEquals(type, layout.getScreen(),
                    "Layout " + layout.getClass().getSimpleName() + " does not pair 1:1 with " + type);
            assertTrue(layout.matches(new ScreenContext(dummyScreen, type)),
                    "Layout " + layout.getClass().getSimpleName() + " does not match " + type);
        }

        for (BazaarScreenType type : BazaarScreenType.values()) {
            if (type.isEager()) {
                assertTrue(type.layout().isEmpty(), "Eager placeholder " + type + " must not have a layout");
            }
        }
    }

    @Test
    void containerAndSignLayoutsAreWellFormedWithUniqueSlotNames() {
        List<ScreenLayout<BazaarScreenType>> layouts = BazaarLayouts.all();
        assertEquals(28, layouts.size());

        int containers = 0;
        int signs = 0;
        for (ScreenLayout<BazaarScreenType> layout : layouts) {
            switch (layout) {
                case ContainerLayout<BazaarScreenType> container -> {
                    containers++;
                    assertFalse(container.getSlots().isEmpty() && container.getRegions().isEmpty(),
                            "ContainerLayout " + container.getClass().getSimpleName() + " is empty");

                    Set<String> names = new HashSet<>();
                    for (SlotSpec spec : container.getSlots()) {
                        assertTrue(names.add(spec.name()),
                                "Duplicate SlotSpec name '" + spec.name() + "' in " + container.getClass().getSimpleName());
                    }
                }
                case SignLayout<BazaarScreenType> sign -> signs++;
            }
        }

        assertEquals(21, containers);
        assertEquals(7, signs);
    }

    @Test
    void capabilityLookupsResolveSellableAndConfirmableLayouts() {
        Screen dummyScreen = mock(Screen.class);

        for (BazaarScreenType type : List.of(
                BazaarScreenType.MAIN_PAGE,
                BazaarScreenType.SEARCH_PAGE,
                BazaarScreenType.PRODUCTS_CATALOG_PAGE,
                BazaarScreenType.PRODUCT_PAGE)) {
            assertTrue(BazaarLayouts.as(new ScreenContext(dummyScreen, type), SellableLayout.class).isPresent(),
                    type + " should implement SellableLayout");
        }

        for (BazaarScreenType type : List.of(
                BazaarScreenType.BUY_ORDER_CONFIRMATION,
                BazaarScreenType.SELL_OFFER_CONFIRMATION,
                BazaarScreenType.INSTANT_SELL_PRODUCT_CONFIRMATION,
                BazaarScreenType.INSTANT_SELL_CATALOG_CONFIRMATION)) {
            assertTrue(BazaarLayouts.as(new ScreenContext(dummyScreen, type), ConfirmableLayout.class).isPresent(),
                    type + " should implement ConfirmableLayout");
        }

        assertTrue(BazaarLayouts.as(new ScreenContext(dummyScreen, BazaarScreenType.ORDERS_PAGE), SellableLayout.class).isEmpty());

        var sellableMatcher = BazaarLayouts.screensOf(SellableLayout.class);
        assertTrue(sellableMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.MAIN_PAGE)));
        assertTrue(sellableMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.PRODUCT_PAGE)));
        assertFalse(sellableMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.ORDERS_PAGE)));

        var orderConfirmMatcher = BazaarLayouts.screensOf(OrderConfirmLayout.class);
        assertTrue(orderConfirmMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.BUY_ORDER_CONFIRMATION)));
        assertTrue(orderConfirmMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.SELL_OFFER_CONFIRMATION)));
        assertFalse(orderConfirmMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.INSTANT_SELL_PRODUCT_CONFIRMATION)));

        var orderOptionsMatcher = BazaarLayouts.screensOf(OrderOptionsLayout.class);
        assertTrue(orderOptionsMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.SELL_OFFER_OPTIONS)));
        assertTrue(orderOptionsMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.PENDING_BUY_ORDER_OPTIONS)));
        assertTrue(orderOptionsMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS)));

        var signTriggerMatcher = BazaarLayouts.screensOf(SignTriggerLayout.class);
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.MAIN_PAGE)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.SEARCH_PAGE)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.INSTANT_BUY)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.BUY_ORDER_AMOUNT)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.BUY_ORDER_PRICE)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.SELL_OFFER_AMOUNT)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.SELL_OFFER_PRICE)));
        assertTrue(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS)));
        assertFalse(signTriggerMatcher.matches(new ScreenContext(dummyScreen, BazaarScreenType.ORDERS_PAGE)));
    }

    @Test
    void everySignLayoutHasPromptLinesAndEverySignTriggerLinksToARegisteredSign() {
        List<ScreenLayout<BazaarScreenType>> all = BazaarLayouts.all();
        for (ScreenLayout<BazaarScreenType> layout : all) {
            if (layout instanceof SignLayout<BazaarScreenType> sign) {
                assertFalse(sign.getPromptLines().isEmpty(),
                        "SignLayout " + sign.getClass().getSimpleName() + " should declare promptLines");
            }
            if (layout instanceof SignTriggerLayout trigger) {
                assertTrue(all.contains(trigger.getSignLayout()),
                        "SignTriggerLayout " + trigger.getClass().getSimpleName() + " links unregistered sign layout");
            }
        }
    }

    @Test
    void customAmountAndCustomPriceMatchBothSignAndRedstoneBlockFixupStates() {
        SimpleContainer signContainer = new SimpleContainer(36);
        signContainer.setItem(16, namedStack(Items.OAK_SIGN, "Custom Amount", List.of()));
        SimpleContainer fixupContainer = new SimpleContainer(36);
        fixupContainer.setItem(16, namedStack(Items.REDSTONE_BLOCK, "Custom Amount", List.of()));

        assertTrue(InstantLayouts.Buy.CUSTOM_AMOUNT.matches(signContainer, 16));
        assertTrue(InstantLayouts.Buy.CUSTOM_AMOUNT.matches(fixupContainer, 16));
        assertTrue(BuyOrderLayouts.Amount.CUSTOM_AMOUNT.matches(signContainer, 16));
        assertTrue(BuyOrderLayouts.Amount.CUSTOM_AMOUNT.matches(fixupContainer, 16));
        assertTrue(SellOfferLayouts.Amount.CUSTOM_AMOUNT.matches(signContainer, 16));
        assertTrue(SellOfferLayouts.Amount.CUSTOM_AMOUNT.matches(fixupContainer, 16));

        SimpleContainer priceSign = new SimpleContainer(36);
        priceSign.setItem(16, namedStack(Items.OAK_SIGN, "Custom Price", List.of("Buy Order Setup")));
        SimpleContainer priceFixup = new SimpleContainer(36);
        priceFixup.setItem(16, namedStack(Items.REDSTONE_BLOCK, "Custom Price", List.of("Buy Order Setup")));

        assertTrue(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(priceSign, 16));
        assertTrue(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(priceFixup, 16));
    }

    @Test
    void essencePresetsAndEmptyBookPriceSlotsMatchLiveTopology() {
        SimpleContainer essenceBuy = new SimpleContainer(36);
        essenceBuy.setItem(10, namedStack(Items.PLAYER_HEAD, "Buy 50!", List.of()));
        essenceBuy.setItem(12, namedStack(Items.CHEST, "Buy 100!", List.of()));
        essenceBuy.setItem(14, namedStack(Items.CHEST, "Buy 500!", List.of()));

        assertTrue(InstantLayouts.Buy.SMALL_PRESET.matches(essenceBuy, 10));
        assertTrue(InstantLayouts.Buy.MEDIUM_PRESET.matches(essenceBuy, 12));
        assertTrue(InstantLayouts.Buy.LARGE_PRESET.matches(essenceBuy, 14));

        SimpleContainer emptyBookPrice = new SimpleContainer(36);
        emptyBookPrice.setItem(11, namedStack(Items.GRAVEL, "50% below lowest offer", List.of("Buy Order Setup")));
        emptyBookPrice.setItem(15, namedStack(Items.OAK_SIGN, "Custom Price", List.of("Buy Order Setup")));

        assertTrue(BuyOrderLayouts.Price.BELOW_LOWEST_OFFER.matches(emptyBookPrice, 11));
        assertTrue(BuyOrderLayouts.Price.CUSTOM_PRICE.matches(emptyBookPrice, 15));
    }

    @Test
    void ordersPageGridProjectionMatchesOrderGridRegion() {
        assertEquals(OrdersPageGrid.COLS, OrdersPageLayout.ORDER_GRID.cols());
        for (int i = 0; i < OrdersPageGrid.SCREEN_CAPACITY; i++) {
            assertEquals(OrdersPageLayout.ORDER_GRID.toScreenSlot(i), OrdersPageGrid.toScreenSlot(i),
                    "Screen slot mismatch for logical position " + i);
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ItemStack namedStack(Item item, String name, List<String> loreLines) {
        ItemStack stack = mock(ItemStack.class);
        Component nameComp = Component.literal(name);
        ItemLore lore = loreLines.isEmpty()
                ? null
                : new ItemLore(loreLines.stream().<Component>map(Component::literal).toList());
        when(stack.isEmpty()).thenReturn(false);
        when(stack.getItem()).thenReturn(item);
        when(stack.is(any(Item.class))).thenAnswer(inv -> inv.getArgument(0) == item);
        when(stack.get(DataComponents.CUSTOM_NAME)).thenReturn(nameComp);
        when(stack.get(DataComponents.LORE)).thenReturn(lore);
        when(stack.getComponents()).thenReturn(mock(DataComponentMap.class, inv -> {
            if ("get".equals(inv.getMethod().getName()) && inv.getArgument(0) == DataComponents.LORE) {
                return lore;
            }
            return null;
        }));
        return stack;
    }
}
