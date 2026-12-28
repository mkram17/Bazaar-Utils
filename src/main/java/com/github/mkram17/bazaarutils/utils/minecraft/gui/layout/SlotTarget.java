package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.EnumSet;
import java.util.function.Predicate;

/**
 * Composable matcher over any {@link SlotZone} targeted by a {@link ContainerInteraction}.
 */
@FunctionalInterface
public interface SlotTarget {
    boolean matches(@NotNull ContainerInteraction interaction);

    static @NotNull SlotTarget inZone(@NotNull SlotZone first, @NotNull SlotZone... rest) {
        EnumSet<SlotZone> zones = EnumSet.of(first, rest);

        return interaction -> zones.contains(interaction.zone());
    }

    static @NotNull SlotTarget topContainer() {
        return inZone(SlotZone.TOP_CONTAINER);
    }

    static @NotNull SlotTarget playerInventory() {
        return inZone(SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR);
    }

    static @NotNull SlotTarget hotbar() {
        return inZone(SlotZone.PLAYER_HOTBAR);
    }

    static @NotNull SlotTarget outside() {
        return inZone(SlotZone.OUTSIDE);
    }

    default @NotNull SlotTarget occupied() {
        return interaction -> matches(interaction) && !interaction.item().isEmpty();
    }

    default @NotNull SlotTarget and(@NotNull Predicate<ItemStack> stackPredicate) {
        return interaction -> matches(interaction) && stackPredicate.test(interaction.item());
    }

    default @NotNull SlotTarget or(@NotNull SlotTarget other) {
        return interaction -> matches(interaction) || other.matches(interaction);
    }
}
