package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BazaarInputProfileTest {
    @Test
    void enforcesAllHypixelInputProfiles() {
        List<ContainerAction> hotbar = List.of(
                new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)),
                new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(5)),
                new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(8)));
        ContainerAction quickCraft = new ContainerAction.QuickCraft(
                ContainerAction.DragPhase.CONTINUE, ContainerAction.DragMode.SPLIT_EVEN);
        ContainerAction raw = new ContainerAction.Raw(ContainerInput.PICKUP, 3);

        // Profile A: Standard Bazaar chest controls
        assertTrue(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.LEFT));
        assertTrue(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.RIGHT));
        assertTrue(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.DROP_ONE));
        hotbar.forEach(a -> assertTrue(BazaarInputProfile.STANDARD_BUTTON.test(a)));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.SHIFT_LEFT));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.SHIFT_RIGHT));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.SWAP_OFFHAND));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.DROP_STACK));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.CLONE));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(ContainerAction.PICKUP_ALL));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(quickCraft));
        assertFalse(BazaarInputProfile.STANDARD_BUTTON.test(raw));

        // Profile B: ORDERS_PAGE CLAIM_ALL_COINS hopper (Standard + Ctrl+Q)
        assertTrue(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.LEFT));
        assertTrue(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.RIGHT));
        assertTrue(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.DROP_ONE));
        assertTrue(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.DROP_STACK));
        hotbar.forEach(a -> assertTrue(BazaarInputProfile.CLAIM_ALL_COINS.test(a)));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.SHIFT_LEFT));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.SHIFT_RIGHT));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.SWAP_OFFHAND));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(ContainerAction.CLONE));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(quickCraft));
        assertFalse(BazaarInputProfile.CLAIM_ALL_COINS.test(raw));

        // Profile C: ORDERS_PAGE order slots (Click | Swap | Drop)
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.LEFT));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.RIGHT));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.SHIFT_LEFT));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.SHIFT_RIGHT));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.SWAP_OFFHAND));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.DROP_ONE));
        assertTrue(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.DROP_STACK));
        hotbar.forEach(a -> assertTrue(BazaarInputProfile.ORDER_SLOT.test(a)));
        assertFalse(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.CLONE));
        assertFalse(BazaarInputProfile.ORDER_SLOT.test(ContainerAction.PICKUP_ALL));
        assertFalse(BazaarInputProfile.ORDER_SLOT.test(quickCraft));
        assertFalse(BazaarInputProfile.ORDER_SLOT.test(raw));

        // Profile D: Player-inventory jump to PRODUCT_PAGE (Click | Swap | Drop)
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.LEFT));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.RIGHT));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.SHIFT_LEFT));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.SHIFT_RIGHT));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.SWAP_OFFHAND));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.DROP_ONE));
        assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.DROP_STACK));
        hotbar.forEach(a -> assertTrue(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(a)));
        assertFalse(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(ContainerAction.CLONE));
        assertFalse(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(quickCraft));
        assertFalse(BazaarInputProfile.PLAYER_INVENTORY_JUMP.test(raw));

        // NONE: Non-interactive display slots
        assertFalse(BazaarInputProfile.NONE.test(ContainerAction.LEFT));
        assertFalse(BazaarInputProfile.NONE.test(ContainerAction.RIGHT));
        assertFalse(BazaarInputProfile.NONE.test(ContainerAction.SHIFT_LEFT));
        assertFalse(BazaarInputProfile.NONE.test(ContainerAction.DROP_ONE));
    }
}
