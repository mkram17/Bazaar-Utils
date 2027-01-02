package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.StubContainer;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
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

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("ContainerAction & ContainerInteraction")
class ContainerActionTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Vanilla packet round-trip")
    class VanillaRoundTrip {
        @ParameterizedTest(name = "{0}")
        @MethodSource("allCanonicalVariants")
        @DisplayName("round-trips every canonical and raw variant losslessly")
        void roundTripsEveryVariant(ContainerAction action) {
            ContainerAction roundTripped = ContainerAction.fromVanilla(action.containerInput(), action.buttonNum());
            assertEquals(action, roundTripped);
            assertEquals(action.containerInput(), roundTripped.containerInput());
            assertEquals(action.buttonNum(), roundTripped.buttonNum());
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("hostileVanillaPairs")
        @DisplayName("preserves exact (ContainerInput, button) across all valid and hostile button codes")
        void preservesExactPacketPairAcrossHostileButtons(RawPair pair) {
            ContainerAction decoded = ContainerAction.fromVanilla(pair.input(), pair.button());
            assertEquals(pair.input(), decoded.containerInput());
            assertEquals(pair.button(), decoded.buttonNum());
        }

        @ParameterizedTest(name = "CLONE({0}) -> button={0}")
        @CsvSource(delimiter = '|', value = {
                "0 | true",
                "2 | false"
        })
        @DisplayName("distinguishes keyboard CLONE(0) singleton from middle-click CLONE(2) while matching Clone")
        void preservesCloneButtonCode(int button, boolean expectSingleton) {
            ContainerAction decoded = ContainerAction.fromVanilla(ContainerInput.CLONE, button);
            ContainerAction.Clone clone = assertInstanceOf(ContainerAction.Clone.class, decoded);
            assertEquals(button, clone.buttonNum());
            assertEquals(expectSingleton, clone == ContainerAction.CLONE);
            assertEquals(expectSingleton, clone.equals(new ContainerAction.Clone()));
        }

        @ParameterizedTest(name = "QUICK_CRAFT({0}) -> Raw")
        @ValueSource(ints = {-4, -1, 3, 7, 11, 12, 15, 16, 32, 99})
        @DisplayName("decodes invalid and high-bit QUICK_CRAFT codes as Raw without masking away upper bits")
        void decodesInvalidQuickCraftAsRaw(int button) {
            ContainerAction decoded = ContainerAction.fromVanilla(ContainerInput.QUICK_CRAFT, button);
            ContainerAction.Raw raw = assertInstanceOf(ContainerAction.Raw.class, decoded);
            assertEquals(ContainerInput.QUICK_CRAFT, raw.input());
            assertEquals(button, raw.button());
        }

        @Test
        @DisplayName("uses Inventory.SLOT_OFFHAND for SWAP_OFFHAND")
        void offhandSwapUsesInventoryOffhandCode() {
            assertEquals(Inventory.SLOT_OFFHAND, ContainerAction.SWAP_OFFHAND.buttonNum());
            assertEquals(ContainerInput.SWAP, ContainerAction.SWAP_OFFHAND.containerInput());
            assertEquals(ContainerAction.SWAP_OFFHAND, ContainerAction.fromVanilla(ContainerInput.SWAP, Inventory.SLOT_OFFHAND));
        }

        @ParameterizedTest(name = "slot={0}")
        @ValueSource(ints = {-1, 9, 40, 100})
        @DisplayName("rejects out-of-range hotbar swap slots")
        void rejectsOutOfRangeHotbarSlots(int slot) {
            assertThrows(IllegalArgumentException.class, () -> new ContainerAction.SwapTarget.Hotbar(slot));
        }

        Stream<ContainerAction> allCanonicalVariants() {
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
            actions.add(new ContainerAction.Clone(2));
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
            actions.add(new ContainerAction.Raw(ContainerInput.QUICK_CRAFT, 16));
            actions.add(new ContainerAction.Raw(ContainerInput.QUICK_CRAFT, -4));

            return actions.stream();
        }

        Stream<RawPair> hostileVanillaPairs() {
            int[] buttons = {-999, -4, -1, 0, 1, 2, 3, 8, 9, 10, 11, 12, 15, 16, 40, 41, 99};
            List<RawPair> pairs = new ArrayList<>();
            for (ContainerInput input : ContainerInput.values()) {
                for (int button : buttons) {
                    pairs.add(new RawPair(input, button));
                }
            }

            return pairs.stream();
        }

        record RawPair(ContainerInput input, int button) {
            @Override
            public String toString() {
                return input + "(" + button + ")";
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Pure input predicates")
    class PureInputPredicates {
        @ParameterizedTest(name = "{0}")
        @MethodSource("predicateCases")
        @DisplayName("classifies every sealed ContainerAction subtype accurately")
        void classifiesEveryVariant(PredicateCase testCase) {
            ContainerAction action = testCase.action();
            assertEquals(testCase.left(), action.isLeftClick(), "isLeftClick");
            assertEquals(testCase.right(), action.isRightClick(), "isRightClick");
            assertEquals(testCase.shiftLeft(), action.isShiftLeftClick(), "isShiftLeftClick");
            assertEquals(testCase.shiftRight(), action.isShiftRightClick(), "isShiftRightClick");
            assertEquals(testCase.click(), action.isClick(), "isClick");
            assertEquals(testCase.swap(), action.isSwap(), "isSwap");
            assertEquals(testCase.hotbarSwap(), action.isHotbarSwap(), "isHotbarSwap");
            assertEquals(testCase.offhandSwap(), action.isOffhandSwap(), "isOffhandSwap");
            assertEquals(testCase.drop(), action.isDrop(), "isDrop");
            assertEquals(testCase.keyboard(), action.isKeyboardAction(), "isKeyboardAction");
        }

        Stream<PredicateCase> predicateCases() {
            return Stream.of(
                    new PredicateCase("LEFT", ContainerAction.LEFT,
                            true, false, false, false, true, false, false, false, false, false),
                    new PredicateCase("RIGHT", ContainerAction.RIGHT,
                            false, true, false, false, true, false, false, false, false, false),
                    new PredicateCase("SHIFT_LEFT", ContainerAction.SHIFT_LEFT,
                            false, false, true, false, true, false, false, false, false, false),
                    new PredicateCase("SHIFT_RIGHT", ContainerAction.SHIFT_RIGHT,
                            false, false, false, true, true, false, false, false, false, false),
                    new PredicateCase("SWAP Hotbar(3)", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(3)),
                            false, false, false, false, false, true, true, false, false, true),
                    new PredicateCase("SWAP_OFFHAND", ContainerAction.SWAP_OFFHAND,
                            false, false, false, false, false, true, false, true, false, true),
                    new PredicateCase("DROP_ONE", ContainerAction.DROP_ONE,
                            false, false, false, false, false, false, false, false, true, true),
                    new PredicateCase("DROP_STACK", ContainerAction.DROP_STACK,
                            false, false, false, false, false, false, false, false, true, true),
                    new PredicateCase("CLONE(0)", ContainerAction.CLONE,
                            false, false, false, false, false, false, false, false, false, false),
                    new PredicateCase("CLONE(2)", new ContainerAction.Clone(2),
                            false, false, false, false, false, false, false, false, false, false),
                    new PredicateCase("PICKUP_ALL", ContainerAction.PICKUP_ALL,
                            false, false, false, false, false, false, false, false, false, false),
                    new PredicateCase("QUICK_CRAFT(END, SPLIT_EVEN)",
                            new ContainerAction.QuickCraft(ContainerAction.DragPhase.END, ContainerAction.DragMode.SPLIT_EVEN),
                            false, false, false, false, false, false, false, false, false, false),
                    new PredicateCase("Raw(PICKUP, 3)", new ContainerAction.Raw(ContainerInput.PICKUP, 3),
                            false, false, false, false, false, false, false, false, false, false)
            );
        }

        record PredicateCase(
                String label,
                ContainerAction action,
                boolean left,
                boolean right,
                boolean shiftLeft,
                boolean shiftRight,
                boolean click,
                boolean swap,
                boolean hotbarSwap,
                boolean offhandSwap,
                boolean drop,
                boolean keyboard
        ) {
            @Override
            public String toString() {
                return label;
            }
        }
    }

    @Nested
    @DisplayName("ContainerInteraction value and wither contracts")
    class ContainerInteractionValues {
        @Test
        @DisplayName("derives zone, item, containerSlot, and ItemInfo and updates zone atomically on withSlot")
        void derivesValuesAndUpdatesAtomically() {
            ItemStack topStack = ItemInfoFixtures.itemStack("Top Item");
            ItemStack hotbarStack = ItemInfoFixtures.itemStack("Hotbar Item");
            StubContainer top = StubContainer.chest(3).put(5, topStack);
            Inventory playerInv = StubContainer.stubPlayerInventory(2, hotbarStack);

            Slot topSlot = new Slot(top, 5, 0, 0);
            topSlot.index = 5;
            Slot hotbarSlot = new Slot(playerInv, 2, 0, 0);
            hotbarSlot.index = 56;

            ContainerInteraction interaction = ContainerInteraction.of(
                    topSlot, 5, ContainerAction.LEFT, InteractionSource.USER, false);
            assertEquals(SlotZone.TOP_CONTAINER, interaction.zone());
            assertSame(topStack, interaction.item());
            assertEquals(5, interaction.containerSlot().orElseThrow());
            assertEquals(5, interaction.toItemInfo().orElseThrow().slotIndex());
            assertSame(topStack, interaction.toItemInfo().orElseThrow().itemStack());

            ContainerInteraction remappedAction = interaction.withAction(ContainerAction.SHIFT_RIGHT);
            assertEquals(ContainerAction.SHIFT_RIGHT, remappedAction.action());
            assertEquals(SlotZone.TOP_CONTAINER, remappedAction.zone());
            assertEquals(ContainerAction.LEFT, interaction.action());

            ContainerInteraction movedToHotbar = interaction.withSlot(hotbarSlot, 56);
            assertEquals(SlotZone.PLAYER_HOTBAR, movedToHotbar.zone());
            assertEquals(56, movedToHotbar.slotId());
            assertEquals(2, movedToHotbar.containerSlot().orElseThrow());
            assertSame(hotbarStack, movedToHotbar.item());

            ContainerInteraction movedOutside = interaction.withSlot(null, AbstractContainerMenu.SLOT_CLICKED_OUTSIDE);
            assertEquals(SlotZone.OUTSIDE, movedOutside.zone());
            assertTrue(movedOutside.item().isEmpty());
            assertTrue(movedOutside.containerSlot().isEmpty());
            assertTrue(movedOutside.toItemInfo().isEmpty());

            ContainerInteraction movedBorder = interaction.withSlot(null, -1);
            assertEquals(SlotZone.BORDER, movedBorder.zone());
        }
    }
}
