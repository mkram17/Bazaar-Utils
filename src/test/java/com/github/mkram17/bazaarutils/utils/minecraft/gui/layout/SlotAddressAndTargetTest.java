package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SlotAddressAndTargetTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void slotAddressFixedFromEndAndRange() {
        var fixed = SlotAddress.fixed(13);
        assertTrue(fixed.contains(13, 27));
        assertFalse(fixed.contains(12, 27));
        assertFalse(fixed.contains(13, 9));

        var fromEnd = SlotAddress.fromEnd(3);
        assertTrue(fromEnd.contains(50, 54));
        assertFalse(fromEnd.contains(51, 54));
        assertTrue(fromEnd.contains(23, 27));
        assertFalse(fromEnd.contains(-1, 2));

        var range = SlotAddress.range(15, 16);
        assertTrue(range.contains(15, 27));
        assertTrue(range.contains(16, 27));
        assertFalse(range.contains(14, 27));
        assertFalse(range.contains(17, 27));
        assertThrows(IllegalArgumentException.class, () -> SlotAddress.range(16, 15));
    }

    @Test
    void slotSpecMatchesTopContainerAndExcludesPlayerInventoryAndWrongItems() {
        SimpleContainer container = new SimpleContainer(27);
        container.setItem(13, stackOf(Items.HOPPER));
        container.setItem(14, stackOf(Items.CHEST));

        SlotSpec hopperSpec = SlotSpec.of(
                "TEST_HOPPER", SlotAddress.fixed(13), query -> query.itemType(Items.HOPPER), action -> true);

        assertTrue(hopperSpec.resolve(container).isPresent());
        assertEquals(13, hopperSpec.resolve(container).orElseThrow().slotIndex());
        assertTrue(hopperSpec.matches(container, 13));
        assertFalse(hopperSpec.matches(container, 14));

        var matching = interactionFor(new Slot(container, 13, 0, 0), 13, SlotZone.TOP_CONTAINER);
        assertTrue(hopperSpec.matches(matching));

        var wrongSlot = interactionFor(new Slot(container, 14, 0, 0), 14, SlotZone.TOP_CONTAINER);
        assertFalse(hopperSpec.matches(wrongSlot));

        Inventory playerInv = mock(Inventory.class);
        ItemStack playerHopper = stackOf(Items.HOPPER);
        when(playerInv.getItem(13)).thenReturn(playerHopper);
        var playerInteraction = interactionFor(new Slot(playerInv, 13, 0, 0), 40, SlotZone.PLAYER_MAIN);
        assertFalse(hopperSpec.matches(playerInteraction));

        var outside = new ContainerInteraction(
                null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, SlotZone.OUTSIDE,
                ContainerAction.DROP_ONE, InteractionSource.USER, false);
        assertFalse(hopperSpec.matches(outside));
    }

    @ParameterizedTest
    @ValueSource(ints = {27, 36, 45, 54})
    void slotRegionMatchesLegacyOrdersPageGridMath(int containerSize) {
        SlotRegion orderGrid = new SlotRegion("ORDER_GRID", 1, 7, 1, 1, true, action -> true);
        int contentStart = 10;
        int rowStride = 9;
        int cols = 7;

        for (int slot = 0; slot < containerSize; slot++) {
            boolean legacyIsOrder = slot >= contentStart
                    && slot < containerSize - rowStride
                    && ((slot - contentStart) % rowStride) < cols;
            assertEquals(legacyIsOrder, orderGrid.contains(slot, containerSize),
                    "Mismatch for slot=" + slot + " containerSize=" + containerSize);
        }

        for (int logical = 0; logical < 28; logical++) {
            int legacySlot = contentStart + (logical / cols) * rowStride + (logical % cols);
            assertEquals(legacySlot, orderGrid.toScreenSlot(logical));
            assertEquals(logical, orderGrid.toLogicalIndex(legacySlot, 54).orElseThrow());
        }
        assertTrue(orderGrid.toLogicalIndex(0, 54).isEmpty());
        assertTrue(orderGrid.toLogicalIndex(53, 54).isEmpty());
    }

    @Test
    void slotTargetCombinatorsOperateAcrossAnyZone() {
        SimpleContainer container = new SimpleContainer(27);
        container.setItem(0, stackOf(Items.DIAMOND));

        var top = interactionFor(new Slot(container, 0, 0, 0), 0, SlotZone.TOP_CONTAINER);

        Inventory inventory = mock(Inventory.class);
        ItemStack goldIngot = stackOf(Items.GOLD_INGOT);
        when(inventory.getItem(2)).thenReturn(goldIngot);
        when(inventory.getItem(10)).thenReturn(ItemStack.EMPTY);
        var hotbar = interactionFor(new Slot(inventory, 2, 0, 0), 29, SlotZone.PLAYER_HOTBAR);
        var emptyMain = interactionFor(new Slot(inventory, 10, 0, 0), 28, SlotZone.PLAYER_MAIN);
        var outside = new ContainerInteraction(
                null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, SlotZone.OUTSIDE,
                ContainerAction.LEFT, InteractionSource.USER, false);

        assertTrue(SlotTarget.playerInventory().matches(hotbar));
        assertTrue(SlotTarget.playerInventory().matches(emptyMain));
        assertFalse(SlotTarget.playerInventory().matches(top));

        assertTrue(SlotTarget.hotbar().occupied().matches(hotbar));
        assertFalse(SlotTarget.playerInventory().occupied().matches(emptyMain));
        assertTrue(SlotTarget.hotbar().and(stack -> stack.is(Items.GOLD_INGOT)).matches(hotbar));
        assertFalse(SlotTarget.hotbar().and(stack -> stack.is(Items.DIAMOND)).matches(hotbar));

        SlotTarget hotbarOrOutside = SlotTarget.hotbar().or(SlotTarget.outside());
        assertTrue(hotbarOrOutside.matches(hotbar));
        assertTrue(hotbarOrOutside.matches(outside));
        assertFalse(hotbarOrOutside.matches(top));
    }

    @Test
    void slotSpecAndRegionAcceptsHonorsInputProfileAndBurstSuppression() {
        SimpleContainer container = new SimpleContainer(54);
        container.setItem(13, stackOf(Items.HOPPER));
        Slot slot = new Slot(container, 13, 0, 0);

        SlotSpec standardButton = SlotSpec.of(
                "TEST_BUTTON",
                SlotAddress.fixed(13),
                query -> query.itemType(Items.HOPPER),
                action -> action.isLeftClick() || action.isRightClick());

        var left = interactionFor(slot, 13, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false);
        var shiftLeft = interactionFor(slot, 13, SlotZone.TOP_CONTAINER, ContainerAction.SHIFT_LEFT, false);
        var burstLeft = interactionFor(slot, 13, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, true);

        assertTrue(standardButton.acceptsAction(ContainerAction.LEFT));
        assertFalse(standardButton.acceptsAction(ContainerAction.SHIFT_LEFT));
        assertTrue(standardButton.accepts(left));
        assertFalse(standardButton.accepts(shiftLeft));
        assertFalse(standardButton.accepts(burstLeft));

        SlotRegion grid = new SlotRegion(
                "GRID", 1, 7, 1, 1, true,
                action -> action.isClick() || action.isDrop());
        assertTrue(grid.accepts(left));
        assertTrue(grid.accepts(shiftLeft));
        assertFalse(grid.accepts(burstLeft));
        assertFalse(grid.accepts(interactionFor(slot, 13, SlotZone.TOP_CONTAINER, ContainerAction.CLONE, false)));

        List<InteractiveTarget> targets = List.of(standardButton, grid);
        for (InteractiveTarget target : targets) {
            assertTrue(target.contains(13, 54));
            assertTrue(target.accepts(left));
            assertFalse(target.accepts(burstLeft));
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ItemStack stackOf(Item item) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.isEmpty()).thenReturn(false);
        when(stack.getItem()).thenReturn(item);
        when(stack.is(any(Item.class))).thenAnswer(inv -> inv.getArgument(0) == item);
        return stack;
    }

    private static ContainerInteraction interactionFor(Slot slot, int slotId, SlotZone zone) {
        return interactionFor(slot, slotId, zone, ContainerAction.LEFT, false);
    }

    private static ContainerInteraction interactionFor(
            Slot slot, int slotId, SlotZone zone, ContainerAction action, boolean doubleClickBurst
    ) {
        return new ContainerInteraction(slot, slotId, zone, action, InteractionSource.USER, doubleClickBurst);
    }
}
