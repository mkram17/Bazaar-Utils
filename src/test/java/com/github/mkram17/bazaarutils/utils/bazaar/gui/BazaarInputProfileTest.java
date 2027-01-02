package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("BazaarInputProfile")
class BazaarInputProfileTest {
    private static final List<ContainerAction> HOTBAR_SWAPS = IntStream.rangeClosed(0, 8)
            .<ContainerAction>mapToObj(slot -> new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(slot)))
            .toList();

    private static final List<ContainerAction> ALL_ACTIONS = Stream.concat(
            Stream.of(
                    ContainerAction.LEFT,
                    ContainerAction.RIGHT,
                    ContainerAction.SHIFT_LEFT,
                    ContainerAction.SHIFT_RIGHT,
                    ContainerAction.SWAP_OFFHAND,
                    ContainerAction.DROP_ONE,
                    ContainerAction.DROP_STACK,
                    ContainerAction.CLONE,
                    new ContainerAction.Clone(2),
                    ContainerAction.PICKUP_ALL,
                    new ContainerAction.PickupAll(true),
                    new ContainerAction.QuickCraft(ContainerAction.DragPhase.CONTINUE, ContainerAction.DragMode.SPLIT_EVEN),
                    new ContainerAction.Raw(ContainerInput.PICKUP, 3)),
            HOTBAR_SWAPS.stream()
    ).toList();

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Input acceptance matrix")
    class InputAcceptanceMatrix {
        @Test
        @DisplayName("covers every BazaarInputProfile enum constant")
        void coversAllEnumConstants() {
            EnumSet<BazaarInputProfile> covered = EnumSet.noneOf(BazaarInputProfile.class);
            profileCases().map(ProfileCase::profile).forEach(covered::add);
            assertEquals(EnumSet.allOf(BazaarInputProfile.class), covered);
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("profileCases")
        @DisplayName("accepts the exact Hypixel-verified action set across every ContainerAction family")
        void acceptsExactActionSet(ProfileCase testCase) {
            for (ContainerAction action : ALL_ACTIONS) {
                boolean expected = testCase.expectedAccepted().contains(action);
                assertEquals(expected, testCase.profile().test(action),
                        () -> testCase.profile() + " mismatch for " + action);
            }
        }

        Stream<ProfileCase> profileCases() {
            Set<ContainerAction> standard = new HashSet<>();
            standard.add(ContainerAction.LEFT);
            standard.add(ContainerAction.RIGHT);
            standard.add(ContainerAction.DROP_ONE);
            standard.addAll(HOTBAR_SWAPS);

            Set<ContainerAction> claimAll = new HashSet<>(standard);
            claimAll.add(ContainerAction.DROP_STACK);

            Set<ContainerAction> clickSwapDrop = new HashSet<>(claimAll);
            clickSwapDrop.add(ContainerAction.SHIFT_LEFT);
            clickSwapDrop.add(ContainerAction.SHIFT_RIGHT);
            clickSwapDrop.add(ContainerAction.SWAP_OFFHAND);

            return Stream.of(
                    new ProfileCase(BazaarInputProfile.STANDARD_BUTTON, Set.copyOf(standard)),
                    new ProfileCase(BazaarInputProfile.CLAIM_ALL_COINS, Set.copyOf(claimAll)),
                    new ProfileCase(BazaarInputProfile.ORDER_SLOT, Set.copyOf(clickSwapDrop)),
                    new ProfileCase(BazaarInputProfile.PLAYER_INVENTORY_JUMP, Set.copyOf(clickSwapDrop)),
                    new ProfileCase(BazaarInputProfile.NONE, Set.of()));
        }

        record ProfileCase(BazaarInputProfile profile, Set<ContainerAction> expectedAccepted) {
            @Override
            public String toString() {
                return profile.name();
            }
        }
    }
}
