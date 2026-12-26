package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.mockito.Mockito;

/**
 * Real in-memory {@link SimpleContainer}-backed container fixture for GUI and capture tests.
 *
 * <p>Resolves {@link SlotLookup.IndexReference} and {@link BazaarSlots.BazaarSlot} positions
 * directly from their slot range against this container's size.
 */
public final class StubContainer extends SimpleContainer {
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
        ChestMenu menu = Mockito.mock(ChestMenu.class, Mockito.withSettings().stubOnly());
        Mockito.when(menu.getContainer()).thenReturn(this);

        ContainerScreen screen = Mockito.mock(ContainerScreen.class, Mockito.withSettings().stubOnly());
        Mockito.when(screen.getMenu()).thenReturn(menu);
        return screen;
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
}
