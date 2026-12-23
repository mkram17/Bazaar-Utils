package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SlotZoneTest {
    @Test
    void classifiesNullSlotAsOutsideOrBorder() {
        assertEquals(SlotZone.OUTSIDE, SlotZone.of(null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE));
        assertEquals(SlotZone.BORDER, SlotZone.of(null, -1));
        assertEquals(SlotZone.BORDER, SlotZone.of(null, 0));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 10, 26, 53})
    void classifiesNonInventoryContainerAsTopContainer(int containerSlot) {
        Container container = mock(Container.class);
        Slot slot = new Slot(container, containerSlot, 0, 0);

        SlotZone zone = SlotZone.of(slot, containerSlot);
        assertEquals(SlotZone.TOP_CONTAINER, zone);
        assertTrue(zone.isTopContainer());
        assertFalse(zone.isPlayerInventory());
        assertTrue(zone.isSlot());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4, 8})
    void classifiesHotbarSlots(int containerSlot) {
        Inventory inventory = mock(Inventory.class);
        Slot slot = new Slot(inventory, containerSlot, 0, 0);

        SlotZone zone = SlotZone.of(slot, 54 + 27 + containerSlot);
        assertEquals(SlotZone.PLAYER_HOTBAR, zone);
        assertTrue(zone.isPlayerInventory());
        assertFalse(zone.isTopContainer());
        assertTrue(zone.isSlot());
    }

    @ParameterizedTest
    @ValueSource(ints = {9, 20, 35})
    void classifiesMainInventorySlots(int containerSlot) {
        Inventory inventory = mock(Inventory.class);
        Slot slot = new Slot(inventory, containerSlot, 0, 0);

        SlotZone zone = SlotZone.of(slot, 54 + (containerSlot - 9));
        assertEquals(SlotZone.PLAYER_MAIN, zone);
        assertTrue(zone.isPlayerInventory());
        assertFalse(zone.isTopContainer());
        assertTrue(zone.isSlot());
    }

    @ParameterizedTest
    @ValueSource(ints = {36, 37, 38, 39})
    void classifiesArmorSlots(int containerSlot) {
        Inventory inventory = mock(Inventory.class);
        Slot slot = new Slot(inventory, containerSlot, 0, 0);

        SlotZone zone = SlotZone.of(slot, 5 + (39 - containerSlot));
        assertEquals(SlotZone.PLAYER_ARMOR, zone);
        assertTrue(zone.isPlayerInventory());
        assertTrue(zone.isSlot());
    }

    @Test
    void classifiesOffhandAndUnknownInventorySlot() {
        Inventory inventory = mock(Inventory.class);
        Slot offhand = new Slot(inventory, Inventory.SLOT_OFFHAND, 0, 0);
        assertEquals(SlotZone.PLAYER_OFFHAND, SlotZone.of(offhand, 45));
        assertTrue(SlotZone.PLAYER_OFFHAND.isPlayerInventory());
        assertTrue(SlotZone.PLAYER_OFFHAND.isSlot());

        Slot unexpected = new Slot(inventory, 41, 0, 0);
        assertEquals(SlotZone.BORDER, SlotZone.of(unexpected, 46));
        assertFalse(SlotZone.BORDER.isSlot());
        assertFalse(SlotZone.OUTSIDE.isSlot());
    }

    @Test
    void slotsSetAndPlayerIndexHelperMatchZoneDefinitions() {
        assertEquals(5, SlotZone.SLOTS.size());
        assertTrue(SlotZone.SLOTS.contains(SlotZone.TOP_CONTAINER));
        assertTrue(SlotZone.SLOTS.contains(SlotZone.PLAYER_MAIN));
        assertTrue(SlotZone.SLOTS.contains(SlotZone.PLAYER_HOTBAR));
        assertTrue(SlotZone.SLOTS.contains(SlotZone.PLAYER_ARMOR));
        assertTrue(SlotZone.SLOTS.contains(SlotZone.PLAYER_OFFHAND));
        assertFalse(SlotZone.SLOTS.contains(SlotZone.OUTSIDE));
        assertFalse(SlotZone.SLOTS.contains(SlotZone.BORDER));

        assertEquals(SlotZone.PLAYER_HOTBAR, SlotZone.ofPlayerInventoryIndex(0));
        assertEquals(SlotZone.PLAYER_HOTBAR, SlotZone.ofPlayerInventoryIndex(8));
        assertEquals(SlotZone.PLAYER_MAIN, SlotZone.ofPlayerInventoryIndex(9));
        assertEquals(SlotZone.PLAYER_MAIN, SlotZone.ofPlayerInventoryIndex(35));
        assertEquals(SlotZone.PLAYER_ARMOR, SlotZone.ofPlayerInventoryIndex(36));
        assertEquals(SlotZone.PLAYER_ARMOR, SlotZone.ofPlayerInventoryIndex(39));
        assertEquals(SlotZone.PLAYER_OFFHAND, SlotZone.ofPlayerInventoryIndex(Inventory.SLOT_OFFHAND));
        assertEquals(SlotZone.BORDER, SlotZone.ofPlayerInventoryIndex(99));
    }
}
