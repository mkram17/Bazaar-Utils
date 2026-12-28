package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;

/**
 * Structural zone targeted by a container interaction or item modifier, distinguishing top
 * container slots, player inventory subdivisions, outside-window clicks, and dead GUI border clicks.
 */
public enum SlotZone {
    TOP_CONTAINER,
    PLAYER_MAIN,
    PLAYER_HOTBAR,
    PLAYER_ARMOR,
    PLAYER_OFFHAND,
    OUTSIDE,
    BORDER;

    /** All real inventory/container slot zones (excluding {@link #OUTSIDE} and {@link #BORDER}). */
    public static final EnumSet<SlotZone> SLOTS = EnumSet.of(
            TOP_CONTAINER, PLAYER_MAIN, PLAYER_HOTBAR, PLAYER_ARMOR, PLAYER_OFFHAND);

    public boolean isTopContainer() {
        return this == TOP_CONTAINER;
    }

    public boolean isPlayerInventory() {
        return this == PLAYER_MAIN
                || this == PLAYER_HOTBAR
                || this == PLAYER_ARMOR
                || this == PLAYER_OFFHAND;
    }

    public boolean isSlot() {
        return this != OUTSIDE && this != BORDER;
    }

    public static @NotNull SlotZone ofPlayerInventoryIndex(int containerSlot) {
        if (containerSlot >= 0 && containerSlot <= 8) return PLAYER_HOTBAR;
        if (containerSlot >= 9 && containerSlot <= 35) return PLAYER_MAIN;
        if (containerSlot >= 36 && containerSlot <= 39) return PLAYER_ARMOR;
        if (containerSlot == Inventory.SLOT_OFFHAND) return PLAYER_OFFHAND;
        return BORDER;
    }

    public static @NotNull SlotZone of(@Nullable Slot slot, int slotId) {
        if (slot == null) {
            return slotId == AbstractContainerMenu.SLOT_CLICKED_OUTSIDE ? OUTSIDE : BORDER;
        }
        if (!(slot.container instanceof Inventory)) {
            return TOP_CONTAINER;
        }
        return ofPlayerInventoryIndex(slot.getContainerSlot());
    }
}
