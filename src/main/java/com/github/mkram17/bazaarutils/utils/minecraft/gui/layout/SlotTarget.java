package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;

import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.EnumSet;
import java.util.function.Predicate;

/**
 * Composable matcher over any {@link SlotZone} targeted by a {@link ContainerInteraction}.
 */
@NullMarked
@FunctionalInterface
public interface SlotTarget {
    boolean matches(ContainerInteraction interaction);

    static SlotTarget inZone(SlotZone first, SlotZone... rest) {
        EnumSet<SlotZone> zones = EnumSet.of(first, rest);

        return interaction -> zones.contains(interaction.zone());
    }

    static SlotTarget topContainer() {
        return inZone(SlotZone.TOP_CONTAINER);
    }

    static SlotTarget playerInventory() {
        return inZone(SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR);
    }

    static SlotTarget hotbar() {
        return inZone(SlotZone.PLAYER_HOTBAR);
    }

    static SlotTarget outside() {
        return inZone(SlotZone.OUTSIDE);
    }

    default SlotTarget occupied() {
        return interaction -> matches(interaction) && !interaction.item().isEmpty();
    }

    default SlotTarget and(Predicate<ItemStack> stackPredicate) {
        return interaction -> matches(interaction) && stackPredicate.test(interaction.item());
    }

    default SlotTarget or(SlotTarget other) {
        return interaction -> matches(interaction) || other.matches(interaction);
    }
}
