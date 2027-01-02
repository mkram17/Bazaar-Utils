package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("ContainerQuery")
class ContainerQueryTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Slot selection and bounds clamping")
    class SlotSelectionAndBounds {
        @Test
        @DisplayName("finds first or all non-empty items for at() and range()")
        void findsFirstAndAllNonEmptyItems() {
            StubContainer container = StubContainer.chest(3)
                    .put(2, ItemInfoFixtures.itemStack(Items.HOPPER, "Hopper"))
                    .put(5, ItemInfoFixtures.itemStack(Items.CHEST, "Chest"))
                    .put(10, ItemInfoFixtures.itemStack(Items.HOPPER, "Second Hopper"));

            assertEquals(5, ContainerQuery.at(5).first(container).orElseThrow().slotIndex());
            assertTrue(ContainerQuery.at(4).first(container).isEmpty());
            assertEquals(2, ContainerQuery.range(0, 12).first(container).orElseThrow().slotIndex());
            assertEquals(
                    List.of(2, 5, 10),
                    ContainerQuery.range(0, 12).all(container).stream().map(ItemInfo::slotIndex).toList());
        }

        @ParameterizedTest(name = "range[{0},{1}] on size 27 -> {2}")
        @CsvSource(delimiter = '|', value = {
                "-5 | 2  | 1",
                "25 | 99 | 1",
                "-9 | -1 | 0",
                "27 | 40 | 0"
        })
        @DisplayName("clamps out-of-bounds ranges safely against container size")
        void clampsOutOfBoundsRanges(int min, int max, int expectedCount) {
            StubContainer container = StubContainer.chest(3)
                    .put(0, ItemInfoFixtures.itemStack("Start"))
                    .put(26, ItemInfoFixtures.itemStack("End"));

            assertEquals(expectedCount, ContainerQuery.range(min, max).all(container).size());
        }

        @Test
        @DisplayName("returns empty for negative at(), past-end at(), and 0-slot containers")
        void handlesDegenerateContainersAndSlots() {
            StubContainer empty = StubContainer.ofSize(0);
            StubContainer chest = StubContainer.chest(1).put(0, ItemInfoFixtures.itemStack("Only"));

            assertTrue(ContainerQuery.at(0).first(empty).isEmpty());
            assertTrue(ContainerQuery.range(0, 10).all(empty).isEmpty());
            assertTrue(ContainerQuery.at(-1).first(chest).isEmpty());
            assertTrue(ContainerQuery.at(9).first(chest).isEmpty());
        }
    }

    @Nested
    @DisplayName("Filtering, chaining immutability, and empty stacks")
    class FilteringAndChaining {
        @Test
        @DisplayName("filters by itemType, customName substring, and lore substring while rejecting missing custom names")
        void filtersByItemTypeCustomNameAndLore() {
            StubContainer container = StubContainer.chest(1)
                    .put(0, ItemInfoFixtures.itemStack(Items.OAK_SIGN, null, "Buy Order Setup"))
                    .put(1, ItemInfoFixtures.itemStack(Items.OAK_SIGN, "§eCustom Price", "Buy Order Setup"))
                    .put(2, ItemInfoFixtures.itemStack(Items.REDSTONE_BLOCK, "Custom Price", "Sell Offer Setup"))
                    .put(3, ItemInfoFixtures.itemStack(Items.STONE, "Custom Price", "Buy Order Setup"));

            ContainerQuery query = ContainerQuery.range(0, 8)
                    .itemType(Items.OAK_SIGN, Items.REDSTONE_BLOCK)
                    .withCustomName("Custom Price", "Custom Amount")
                    .withLore("Buy Order Setup");

            assertEquals(List.of(1), query.all(container).stream().map(ItemInfo::slotIndex).toList());
            assertFalse(query.matchesStack(ItemStack.EMPTY));
            assertFalse(ContainerQuery.at(0).matchesStack(ItemStack.EMPTY));
        }

        @Test
        @DisplayName("keeps base query immutable when chaining additional filters")
        void chainingDoesNotMutateBaseQuery() {
            StubContainer container = StubContainer.chest(1)
                    .put(0, ItemInfoFixtures.itemStack(Items.PAPER, "Alpha", "Keep"))
                    .put(1, ItemInfoFixtures.itemStack(Items.PAPER, "Beta", "Other"));

            ContainerQuery base = ContainerQuery.range(0, 8).itemType(Items.PAPER);
            ContainerQuery narrowed = base.withCustomName("Alpha").withLore("Keep");

            assertEquals(2, base.all(container).size());
            assertEquals(1, narrowed.all(container).size());
            assertEquals(0, narrowed.first(container).orElseThrow().slotIndex());
        }
    }
}
