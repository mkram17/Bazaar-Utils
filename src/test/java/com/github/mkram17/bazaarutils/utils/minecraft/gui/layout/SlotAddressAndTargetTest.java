package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.InteractionSource;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

@Tag("unit")
@DisplayName("SlotAddress, SlotSpec, SlotRegion, SlotTarget & ContainerLayout")
class SlotAddressAndTargetTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("SlotAddress addressing rules")
    class SlotAddressRules {
        @ParameterizedTest(name = "Fixed({0}) contains({1}, size={2}) -> {3}")
        @CsvSource(delimiter = '|', value = {
                "13 | 13 | 27 | true",
                "13 | 12 | 27 | false",
                "13 | 13 | 9  | false",
                "-1 | -1 | 27 | false"
        })
        @DisplayName("matches Fixed indices within container bounds")
        void matchesFixed(int index, int candidate, int size, boolean expected) {
            assertEquals(expected, SlotAddress.fixed(index).contains(candidate, size));
        }

        @ParameterizedTest(name = "FromEnd({0}) contains({1}, size={2}) -> {3}")
        @CsvSource(delimiter = '|', value = {
                "3  | 50 | 54 | true",
                "3  | 51 | 54 | false",
                "3  | 23 | 27 | true",
                "3  | -1 | 2  | false",
                "0  | -1 | 0  | false",
                "-1 | 27 | 27 | false"
        })
        @DisplayName("resolves FromEnd offsets and rejects out-of-bounds containers")
        void matchesFromEnd(int offset, int candidate, int size, boolean expected) {
            SlotAddress.FromEnd fromEnd = SlotAddress.fromEnd(offset);
            assertEquals(expected, fromEnd.contains(candidate, size));
            assertEquals(size - 1 - offset, fromEnd.resolveIndex(size));
        }

        @ParameterizedTest(name = "Range[{0},{1}] contains({2}, size={3}) -> {4}")
        @CsvSource(delimiter = '|', value = {
                "15 | 16 | 15 | 27 | true",
                "15 | 16 | 16 | 27 | true",
                "15 | 16 | 14 | 27 | false",
                "15 | 16 | 17 | 27 | false",
                "-2 | 2  | -1 | 9  | false",
                "-2 | 2  | 0  | 9  | true",
                "25 | 30 | 26 | 27 | true",
                "25 | 30 | 27 | 27 | false"
        })
        @DisplayName("clamps Range containment against container bounds and rejects inverted ranges")
        void matchesRange(int min, int max, int candidate, int size, boolean expected) {
            assertEquals(expected, SlotAddress.range(min, max).contains(candidate, size));
            assertThrows(IllegalArgumentException.class, () -> SlotAddress.range(16, 15));
        }

        @Test
        @DisplayName("builds ContainerQuery matching the addressed slots")
        void buildsMatchingQueries() {
            StubContainer container = StubContainer.chest(3)
                    .put(13, ItemInfoFixtures.itemStack(Items.HOPPER, "Center"))
                    .put(23, ItemInfoFixtures.itemStack(Items.BOOK, "Orders"));

            assertEquals(13, SlotAddress.fixed(13).query(container).first(container).orElseThrow().slotIndex());
            assertEquals(23, SlotAddress.fromEnd(3).query(container).first(container).orElseThrow().slotIndex());
            assertEquals(
                    List.of(13, 23),
                    SlotAddress.range(10, 26).query(container).all(container).stream().map(ItemInfo::slotIndex).toList());
        }
    }

    @Nested
    @DisplayName("SlotSpec and ContainerLayout resolution")
    class SlotSpecAndContainerLayout {
        @Test
        @DisplayName("matches top-container slots and excludes wrong items, player inventory, and outside/border")
        void matchesTopContainerOnly() {
            ItemStack hopper = ItemInfoFixtures.itemStack(Items.HOPPER, "Claim All");
            StubContainer container = StubContainer.chest(3)
                    .put(13, hopper)
                    .put(14, ItemInfoFixtures.itemStack(Items.CHEST, "Other"));
            Inventory playerInv = StubContainer.stubPlayerInventory(13, hopper);

            SlotSpec spec = SlotSpec.of(
                    "TEST_HOPPER",
                    SlotAddress.fixed(13),
                    query -> query.itemType(Items.HOPPER),
                    action -> action.isLeftClick() || action.isRightClick());

            assertEquals(13, spec.resolve(container).orElseThrow().slotIndex());
            assertTrue(spec.matches(container, 13));
            assertFalse(spec.matches(container, 14));

            Slot top13 = new Slot(container, 13, 0, 0);
            Slot top14 = new Slot(container, 14, 0, 0);
            Slot player13 = new Slot(playerInv, 13, 0, 0);

            ContainerInteraction match = interactionFor(top13, 13, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false);
            assertTrue(spec.matches(match));
            assertTrue(spec.accepts(match));
            assertFalse(spec.accepts(interactionFor(top13, 13, SlotZone.TOP_CONTAINER, ContainerAction.SHIFT_LEFT, false)));
            assertFalse(spec.accepts(interactionFor(top13, 13, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, true)));
            assertFalse(spec.matches(interactionFor(top14, 14, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false)));
            assertFalse(spec.matches(interactionFor(player13, 40, SlotZone.PLAYER_MAIN, ContainerAction.LEFT, false)));
            assertFalse(spec.matches(new ContainerInteraction(
                    null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, SlotZone.OUTSIDE,
                    ContainerAction.DROP_ONE, InteractionSource.USER, false)));
            assertFalse(spec.matches(new ContainerInteraction(
                    null, -1, SlotZone.BORDER, ContainerAction.LEFT, InteractionSource.USER, false)));
        }

        @Test
        @DisplayName("extracts chest backing container and resolves SlotSpec only when screen type matches")
        void resolvesContainerLayoutByScreenContext() {
            SlotSpec hopperSpec = SlotSpec.of("HOPPER", SlotAddress.fixed(13), query -> query.itemType(Items.HOPPER), address -> true);
            ContainerLayout<BazaarScreenType> layout = new ContainerLayout<>() {
                @Override
                public @NotNull BazaarScreenType getScreen() {
                    return BazaarScreenType.ORDERS_PAGE;
                }

                @Override
                public @NotNull List<SlotSpec> getSlots() {
                    return List.of(hopperSpec);
                }
            };

            StubContainer container = StubContainer.chest(3).put(13, ItemInfoFixtures.itemStack(Items.HOPPER, "Hopper"));
            ContainerScreen screen = container.asContainerScreen();

            ScreenContext matchingCtx = new ScreenContext(screen, BazaarScreenType.ORDERS_PAGE);
            ScreenContext wrongTypeCtx = new ScreenContext(screen, BazaarScreenType.MAIN_PAGE);
            ScreenContext nonChestCtx = new ScreenContext(mock(Screen.class), BazaarScreenType.ORDERS_PAGE);

            assertSame(container, ContainerLayout.containerOf(matchingCtx).orElseThrow());
            assertTrue(ContainerLayout.containerOf(nonChestCtx).isEmpty());
            assertEquals(13, layout.resolve(matchingCtx, hopperSpec).orElseThrow().slotIndex());
            assertTrue(layout.resolve(wrongTypeCtx, hopperSpec).isEmpty());
            assertTrue(layout.resolve(nonChestCtx, hopperSpec).isEmpty());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SlotRegion geometry, validation, and item scanning")
    class SlotRegionGeometryAndItems {
        @ParameterizedTest(name = "{0}")
        @MethodSource("invalidRegions")
        @DisplayName("rejects invalid column and row bounds")
        void rejectsInvalidBounds(InvalidRegionCase c) {
            assertThrows(IllegalArgumentException.class,
                    () -> new SlotRegion("BAD", c.sc(), c.ec(), c.sr(), c.er(), c.tailRelative(), address -> true));
        }

        @ParameterizedTest(name = "containerSize={0}")
        @ValueSource(ints = {27, 36, 45, 54})
        @DisplayName("matches legacy Orders-page grid math and round-trips logical indices across chest sizes")
        void matchesGridMathAcrossChestSizes(int containerSize) {
            SlotRegion orderGrid = new SlotRegion("ORDER_GRID", 1, 7, 1, 1, true, address -> true);
            assertEquals(7, orderGrid.cols());

            for (int slot = 0; slot < containerSize; slot++) {
                boolean expected = slot >= 10 && slot < containerSize - 9 && ((slot - 10) % 9) < 7;
                assertEquals(expected, orderGrid.contains(slot, containerSize), "slot=" + slot);
            }

            int expectedRows = (containerSize / 9) - 2;
            for (int logical = 0; logical < expectedRows * 7; logical++) {
                int expectedSlot = 10 + (logical / 7) * 9 + (logical % 7);
                assertEquals(expectedSlot, orderGrid.toScreenSlot(logical));
                assertEquals(logical, orderGrid.toLogicalIndex(expectedSlot, containerSize).orElseThrow());
            }

            assertTrue(orderGrid.toLogicalIndex(0, containerSize).isEmpty());
            assertTrue(orderGrid.toLogicalIndex(containerSize - 1, containerSize).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> orderGrid.toScreenSlot(-1));
        }

        @Test
        @DisplayName("scans occupied region items in row-major order and returns empty when chest is too short")
        void scansItemsAndHandlesShortChest() {
            SlotRegion orderGrid = new SlotRegion("ORDER_GRID", 1, 7, 1, 1, true, address -> true);
            StubContainer tiny = StubContainer.chest(1).put(0, ItemInfoFixtures.itemStack("Border"));
            assertTrue(orderGrid.items(tiny).isEmpty());

            StubContainer chest = StubContainer.chest(4)
                    .put(0, ItemInfoFixtures.itemStack("Top border"))
                    .put(10, ItemInfoFixtures.itemStack("First"))
                    .put(16, ItemInfoFixtures.itemStack("Row1 end"))
                    .put(18, ItemInfoFixtures.itemStack("Left border"))
                    .put(19, ItemInfoFixtures.itemStack("Row2 start"))
                    .put(35, ItemInfoFixtures.itemStack("Bottom border"));

            List<Integer> slots = orderGrid.items(chest).stream().map(ItemInfo::slotIndex).toList();
            assertEquals(List.of(10, 16, 19), slots);
        }

        @Test
        @DisplayName("supports fixed (non-tail-relative) regions and rejects empty stacks or wrong inputs")
        void supportsFixedRegionAndRejectsEmptyOrBurst() {
            SlotRegion fixed = new SlotRegion("FIXED", 2, 3, 1, 2, false, ContainerAction::isClick);
            assertEquals(2, fixed.effectiveEndRow(54));
            assertEquals(2, fixed.effectiveEndRow(27));

            StubContainer chest = StubContainer.chest(4)
                    .put(11, ItemInfoFixtures.itemStack("Occupied"));
            Slot occupied = new Slot(chest, 11, 0, 0);
            Slot empty = new Slot(chest, 12, 0, 0);

            assertTrue(fixed.accepts(interactionFor(occupied, 11, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false)));
            assertFalse(fixed.accepts(interactionFor(occupied, 11, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, true)));
            assertFalse(fixed.accepts(interactionFor(occupied, 11, SlotZone.TOP_CONTAINER, ContainerAction.CLONE, false)));
            assertFalse(fixed.matches(interactionFor(empty, 12, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false)));
        }

        Stream<InvalidRegionCase> invalidRegions() {
            return Stream.of(
                    new InvalidRegionCase("startCol < 0", -1, 7, 1, 1, true),
                    new InvalidRegionCase("endCol > 8", 1, 9, 1, 1, true),
                    new InvalidRegionCase("startCol > endCol", 5, 3, 1, 1, true),
                    new InvalidRegionCase("startRow < 0", 1, 7, -1, 1, true),
                    new InvalidRegionCase("negative tail-relative endRow offset", 1, 7, 1, -1, true),
                    new InvalidRegionCase("absolute endRow < startRow", 1, 7, 3, 2, false));
        }

        record InvalidRegionCase(String label, int sc, int ec, int sr, int er, boolean tailRelative) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("SlotTarget combinators")
    class SlotTargetCombinators {
        @Test
        @DisplayName("composes zone, occupancy, stack predicate, and disjunction combinators")
        void composesTargetCombinators() {
            StubContainer container = StubContainer.chest(3).put(0, ItemInfoFixtures.itemStack(Items.DIAMOND, "Diamond"));
            Inventory inventory = StubContainer.stubPlayerInventory(2, ItemInfoFixtures.itemStack(Items.GOLD_INGOT, "Gold"));

            ContainerInteraction top = interactionFor(new Slot(container, 0, 0, 0), 0, SlotZone.TOP_CONTAINER, ContainerAction.LEFT, false);
            ContainerInteraction hotbar = interactionFor(new Slot(inventory, 2, 0, 0), 56, SlotZone.PLAYER_HOTBAR, ContainerAction.LEFT, false);
            ContainerInteraction emptyMain = interactionFor(new Slot(inventory, 10, 0, 0), 28, SlotZone.PLAYER_MAIN, ContainerAction.LEFT, false);
            ContainerInteraction outside = new ContainerInteraction(
                    null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE, SlotZone.OUTSIDE,
                    ContainerAction.LEFT, InteractionSource.USER, false);

            assertTrue(SlotTarget.topContainer().matches(top));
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
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static ContainerInteraction interactionFor(
            Slot slot, int slotId, SlotZone zone, ContainerAction action, boolean doubleClickBurst
    ) {
        return new ContainerInteraction(slot, slotId, zone, action, InteractionSource.USER, doubleClickBurst);
    }
}
