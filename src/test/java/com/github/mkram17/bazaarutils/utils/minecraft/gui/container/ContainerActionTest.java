package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContainerActionTest {
    @Test
    void roundTripsEveryValidVariant() {
        List<ContainerAction> actions = new ArrayList<>();
        actions.add(ContainerAction.LEFT);
        actions.add(ContainerAction.RIGHT);
        actions.add(ContainerAction.SHIFT_LEFT);
        actions.add(ContainerAction.SHIFT_RIGHT);
        for (int hotbar = 0; hotbar <= 8; hotbar++) {
            actions.add(new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(hotbar)));
        }
        actions.add(ContainerAction.SWAP_OFFHAND);
        actions.add(ContainerAction.DROP_ONE);
        actions.add(ContainerAction.DROP_STACK);
        actions.add(ContainerAction.CLONE);
        actions.add(ContainerAction.PICKUP_ALL);
        actions.add(new ContainerAction.PickupAll(true));
        for (ContainerAction.DragPhase phase : ContainerAction.DragPhase.values()) {
            for (ContainerAction.DragMode mode : ContainerAction.DragMode.values()) {
                actions.add(new ContainerAction.QuickCraft(phase, mode));
            }
        }
        actions.add(new ContainerAction.Raw(ContainerInput.PICKUP, 3));
        actions.add(new ContainerAction.Raw(ContainerInput.QUICK_MOVE, 5));
        actions.add(new ContainerAction.Raw(ContainerInput.SWAP, 9));
        actions.add(new ContainerAction.Raw(ContainerInput.THROW, 2));
        actions.add(new ContainerAction.Raw(ContainerInput.PICKUP_ALL, 2));
        actions.add(new ContainerAction.Raw(ContainerInput.QUICK_CRAFT, AbstractContainerMenu.getQuickcraftMask(3, 0)));

        for (ContainerAction action : actions) {
            ContainerAction roundTripped = ContainerAction.fromVanilla(action.containerInput(), action.buttonNum());
            assertEquals(action, roundTripped, "Failed round-trip for " + action);
        }
    }

    @Test
    void offhandSwapUsesInventoryOffhandCode() {
        assertEquals(Inventory.SLOT_OFFHAND, ContainerAction.SWAP_OFFHAND.buttonNum());
        assertEquals(ContainerInput.SWAP, ContainerAction.SWAP_OFFHAND.containerInput());
        assertEquals(ContainerAction.SWAP_OFFHAND, ContainerAction.fromVanilla(ContainerInput.SWAP, 40));
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 9, 40, 100})
    void rejectsOutOfRangeHotbarSlots(int slot) {
        assertThrows(IllegalArgumentException.class, () -> new ContainerAction.SwapTarget.Hotbar(slot));
    }

    @Test
    void pureInputPredicatesMatchEachVariant() {
        assertTrue(ContainerAction.LEFT.isLeftClick());
        assertTrue(ContainerAction.LEFT.isClick());
        assertFalse(ContainerAction.LEFT.isRightClick());
        assertFalse(ContainerAction.LEFT.isShiftLeftClick());
        assertFalse(ContainerAction.LEFT.isKeyboardAction());

        assertTrue(ContainerAction.RIGHT.isRightClick());
        assertTrue(ContainerAction.RIGHT.isClick());

        assertTrue(ContainerAction.SHIFT_LEFT.isShiftLeftClick());
        assertTrue(ContainerAction.SHIFT_LEFT.isClick());
        assertFalse(ContainerAction.SHIFT_LEFT.isLeftClick());

        assertTrue(ContainerAction.SHIFT_RIGHT.isShiftRightClick());
        assertTrue(ContainerAction.SHIFT_RIGHT.isClick());
        assertFalse(ContainerAction.SHIFT_RIGHT.isRightClick());

        ContainerAction hotbar3 = new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(3));
        assertTrue(hotbar3.isSwap());
        assertTrue(hotbar3.isHotbarSwap());
        assertFalse(hotbar3.isOffhandSwap());
        assertTrue(hotbar3.isKeyboardAction());

        assertTrue(ContainerAction.SWAP_OFFHAND.isSwap());
        assertTrue(ContainerAction.SWAP_OFFHAND.isOffhandSwap());
        assertFalse(ContainerAction.SWAP_OFFHAND.isHotbarSwap());
        assertTrue(ContainerAction.SWAP_OFFHAND.isKeyboardAction());

        assertTrue(ContainerAction.DROP_ONE.isDrop());
        assertTrue(ContainerAction.DROP_ONE.isKeyboardAction());
        assertTrue(ContainerAction.DROP_STACK.isDrop());
        assertTrue(ContainerAction.DROP_STACK.isKeyboardAction());

        assertFalse(ContainerAction.CLONE.isClick());
        assertFalse(ContainerAction.CLONE.isKeyboardAction());
        assertFalse(ContainerAction.PICKUP_ALL.isClick());
        assertFalse(new ContainerAction.QuickCraft(ContainerAction.DragPhase.END, ContainerAction.DragMode.SPLIT_EVEN).isClick());
    }
}
