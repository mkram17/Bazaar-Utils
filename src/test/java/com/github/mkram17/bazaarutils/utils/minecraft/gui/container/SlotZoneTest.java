package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("SlotZone")
class SlotZoneTest {
    private static final Set<SlotZone> PLAYER_ZONES = EnumSet.of(
            SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR, SlotZone.PLAYER_ARMOR, SlotZone.PLAYER_OFFHAND);

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Zone classification")
    class ZoneClassification {
        @ParameterizedTest(name = "playerIndex={0} -> {1}")
        @CsvSource(delimiter = '|', value = {
                "-1 | BORDER",
                "0  | PLAYER_HOTBAR",
                "4  | PLAYER_HOTBAR",
                "8  | PLAYER_HOTBAR",
                "9  | PLAYER_MAIN",
                "20 | PLAYER_MAIN",
                "35 | PLAYER_MAIN",
                "36 | PLAYER_ARMOR",
                "39 | PLAYER_ARMOR",
                "40 | PLAYER_OFFHAND",
                "41 | BORDER",
                "99 | BORDER"
        })
        @DisplayName("classifies player inventory indices across every subdivision and out-of-range boundary")
        void classifiesPlayerInventoryIndices(int containerSlot, SlotZone expected) {
            assertEquals(expected, SlotZone.ofPlayerInventoryIndex(containerSlot));
        }

        @ParameterizedTest(name = "null slot, slotId={0} -> {1}")
        @CsvSource(delimiter = '|', value = {
                "-999 | OUTSIDE",
                "-1   | BORDER",
                "0    | BORDER",
                "53   | BORDER"
        })
        @DisplayName("classifies null slots as OUTSIDE only for SLOT_CLICKED_OUTSIDE and BORDER otherwise")
        void classifiesNullSlots(int slotId, SlotZone expected) {
            assertEquals(expected, SlotZone.of(null, slotId));
        }

        @ParameterizedTest(name = "top container slot={0}")
        @ValueSource(ints = {0, 10, 26, 53})
        @DisplayName("classifies non-Inventory containers as TOP_CONTAINER")
        void classifiesNonInventoryContainerAsTopContainer(int containerSlot) {
            StubContainer container = StubContainer.chest(6);
            Slot slot = new Slot(container, containerSlot, 0, 0);
            assertEquals(SlotZone.TOP_CONTAINER, SlotZone.of(slot, containerSlot));
        }

        @ParameterizedTest(name = "Inventory slot={0} -> {1}")
        @CsvSource(delimiter = '|', value = {
                "0  | PLAYER_HOTBAR",
                "8  | PLAYER_HOTBAR",
                "9  | PLAYER_MAIN",
                "35 | PLAYER_MAIN",
                "36 | PLAYER_ARMOR",
                "39 | PLAYER_ARMOR",
                "40 | PLAYER_OFFHAND",
                "41 | BORDER"
        })
        @DisplayName("delegates Inventory slots to ofPlayerInventoryIndex regardless of menu slotId")
        void classifiesInventorySlots(int containerSlot, SlotZone expected) {
            Inventory inventory = StubContainer.stubPlayerInventory();
            Slot slot = new Slot(inventory, containerSlot, 0, 0);
            assertEquals(expected, SlotZone.of(slot, 90 + containerSlot));
        }
    }

    @Nested
    @DisplayName("Zone predicates and SLOTS set")
    class ZonePredicatesAndSlotsSet {
        @ParameterizedTest(name = "{0}")
        @EnumSource(SlotZone.class)
        @DisplayName("maintains consistent predicates and SLOTS membership for every SlotZone")
        void maintainsConsistentPredicates(SlotZone zone) {
            boolean expectedTop = zone == SlotZone.TOP_CONTAINER;
            boolean expectedPlayer = PLAYER_ZONES.contains(zone);
            boolean expectedSlot = zone != SlotZone.OUTSIDE && zone != SlotZone.BORDER;

            assertEquals(expectedTop, zone.isTopContainer());
            assertEquals(expectedPlayer, zone.isPlayerInventory());
            assertEquals(expectedSlot, zone.isSlot());
            assertEquals(expectedSlot, SlotZone.SLOTS.contains(zone));
        }
    }
}
