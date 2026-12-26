package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.List;

/**
 * Real in-memory {@link SimpleContainer}-backed container fixture for GUI and capture tests.
 *
 * <p>Resolves {@link SlotLookup.IndexReference} and {@link BazaarSlots.BazaarSlot} positions
 * directly from their slot range against this container's size.
 */
public final class StubContainer extends SimpleContainer {
    public static final int PLAYER_INVENTORY_SIZE = 36;

    private static final int CHEST_COLUMNS = 9;

    public StubContainer(int size) {
        super(size);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull StubContainer chest(int rows) {
        return new StubContainer(rows * CHEST_COLUMNS);
    }

    public static @NotNull StubContainer ofSize(int size) {
        return new StubContainer(size);
    }

    public @NotNull StubContainer put(int slotIndex, @NotNull ItemStack stack) {
        setItem(slotIndex, stack);
        return this;
    }

    public int put(@NotNull SlotLookup.IndexReference reference, @NotNull ItemStack stack) {
        int slotIndex = resolveSlotIndex(reference);
        setItem(slotIndex, stack);
        return slotIndex;
    }

    public int put(@NotNull BazaarSlots.BazaarSlot slot, @NotNull ItemStack stack) {
        return put(slot.ref(), stack);
    }

    public int resolveSlotIndex(@NotNull SlotLookup.IndexReference reference) {
        return reference.query(this)
                .slotRange()
                .min()
                .filter(index -> index >= 0 && index < getContainerSize())
                .orElseThrow(() -> new IllegalStateException(
                        "IndexReference did not match any slot in container of size " + getContainerSize()));
    }

    public int resolveSlotIndex(@NotNull BazaarSlots.BazaarSlot slot) {
        return resolveSlotIndex(slot.ref());
    }

    public @NotNull ContainerScreen asContainerScreen() {
        return createContainerScreen(null);
    }

    public @NotNull ContainerScreen asContainerScreen(@NotNull Inventory playerInventory) {
        return createContainerScreen(playerInventory);
    }

    public static @NotNull InventoryScreen asInventoryScreen(@NotNull Inventory playerInventory) {
        InventoryMenu menu = Mockito.mock(InventoryMenu.class, Mockito.withSettings().stubOnly());
        NonNullList<Slot> slots = NonNullList.create();
        for (int i = 0; i < PLAYER_INVENTORY_SIZE; i++) {
            Slot slot = new Slot(playerInventory, i, 0, 0);
            slot.index = i;
            slots.add(slot);
        }
        MinecraftClientReflection.setMenuSlots(menu, slots);

        InventoryScreen screen = Mockito.mock(InventoryScreen.class, Mockito.withSettings().stubOnly());
        Mockito.when(screen.getMenu()).thenReturn(menu);
        return screen;
    }

    public static @NotNull Slot inventorySlot(@NotNull InventoryScreen screen, int playerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == playerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No inventory slot at index " + playerSlotIndex));
    }

    public static @NotNull Inventory stubPlayerInventory() {
        SimpleContainer backing = new SimpleContainer(PLAYER_INVENTORY_SIZE);
        Inventory inventory = Mockito.mock(Inventory.class, Mockito.withSettings().stubOnly());
        Mockito.when(inventory.getContainerSize()).thenAnswer(invocation -> backing.getContainerSize());
        Mockito.when(inventory.getItem(Mockito.anyInt()))
                .thenAnswer(invocation -> backing.getItem(invocation.getArgument(0, Integer.class)));
        Mockito.doAnswer(invocation -> {
            backing.setItem(invocation.getArgument(0, Integer.class), invocation.getArgument(1, ItemStack.class));
            return null;
        }).when(inventory).setItem(Mockito.anyInt(), Mockito.any(ItemStack.class));
        return inventory;
    }

    public static @NotNull Inventory stubPlayerInventory(int slotIndex, @NotNull ItemStack stack) {
        Inventory inventory = stubPlayerInventory();
        inventory.setItem(slotIndex, stack);
        return inventory;
    }

    public @NotNull Slot slot(@NotNull ContainerScreen screen, int containerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> !(slot.container instanceof Inventory) && slot.getContainerSlot() == containerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No container slot at index " + containerSlotIndex));
    }

    public @NotNull Slot playerSlot(@NotNull ContainerScreen screen, int playerSlotIndex) {
        return screen.getMenu().slots.stream()
                .filter(slot -> slot.container instanceof Inventory && slot.getContainerSlot() == playerSlotIndex)
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("No player inventory slot at index " + playerSlotIndex));
    }

    public @NotNull ContainerLoadedEvent loadedEvent(
            @NotNull ContainerScreen screen,
            @Nullable ScreenType type,
            @NotNull String title
    ) {
        List<Slot> containerSlots = new ArrayList<>();
        List<Slot> playerSlots = new ArrayList<>();
        for (Slot slot : screen.getMenu().slots) {
            if (slot.container instanceof Inventory) {
                playerSlots.add(slot);
            } else {
                containerSlots.add(slot);
            }
        }
        return new ContainerLoadedEvent(screen, type, this, Component.literal(title), containerSlots, playerSlots);
    }

    public @NotNull SlotInteractionEvent clickSlot(
            @NotNull AbstractContainerScreen<?> screen,
            @NotNull Slot slot
    ) {
        return clickSlot(screen, slot, 0, ContainerInput.PICKUP, false);
    }

    public @NotNull SlotInteractionEvent clickSlot(
            @NotNull AbstractContainerScreen<?> screen,
            @NotNull Slot slot,
            int button,
            @NotNull ContainerInput actionType,
            boolean doubleClickBurst
    ) {
        return new SlotInteractionEvent(screen, slot, slot.index, button, actionType, doubleClickBurst);
    }

    public @NotNull SlotInteractionEvent click(
            @NotNull AbstractContainerScreen<?> screen,
            int slotIndex
    ) {
        return click(screen, slotIndex, 0, ContainerInput.PICKUP, false);
    }

    public @NotNull SlotInteractionEvent click(
            @NotNull AbstractContainerScreen<?> screen,
            int slotIndex,
            boolean doubleClickBurst
    ) {
        return click(screen, slotIndex, 0, ContainerInput.PICKUP, doubleClickBurst);
    }

    public @NotNull SlotInteractionEvent click(
            @NotNull AbstractContainerScreen<?> screen,
            int slotIndex,
            int button,
            @NotNull ContainerInput actionType,
            boolean doubleClickBurst
    ) {
        Slot slot = new Slot(this, slotIndex, 0, 0);
        return new SlotInteractionEvent(screen, slot, slotIndex, button, actionType, doubleClickBurst);
    }

    public static @NotNull SlotInteractionEvent clickOn(
            @NotNull AbstractContainerScreen<?> screen,
            @NotNull Container backingContainer,
            int slotIndex,
            int button,
            @NotNull ContainerInput actionType,
            boolean doubleClickBurst
    ) {
        Slot slot = new Slot(backingContainer, slotIndex, 0, 0);
        return new SlotInteractionEvent(screen, slot, slotIndex, button, actionType, doubleClickBurst);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @NotNull ContainerScreen createContainerScreen(@Nullable Inventory playerInventory) {
        ChestMenu menu = Mockito.mock(ChestMenu.class, Mockito.withSettings().stubOnly());
        Mockito.when(menu.getContainer()).thenReturn(this);

        NonNullList<Slot> slots = NonNullList.create();
        int containerSize = getContainerSize();
        for (int i = 0; i < containerSize; i++) {
            Slot slot = new Slot(this, i, 0, 0);
            slot.index = i;
            slots.add(slot);
        }
        if (playerInventory != null) {
            for (int i = 0; i < PLAYER_INVENTORY_SIZE; i++) {
                Slot slot = new Slot(playerInventory, i, 0, 0);
                slot.index = containerSize + i;
                slots.add(slot);
            }
        }
        MinecraftClientReflection.setMenuSlots(menu, slots);

        ContainerScreen screen = Mockito.mock(ContainerScreen.class, Mockito.withSettings().stubOnly());
        Mockito.when(screen.getMenu()).thenReturn(menu);
        return screen;
    }
}
