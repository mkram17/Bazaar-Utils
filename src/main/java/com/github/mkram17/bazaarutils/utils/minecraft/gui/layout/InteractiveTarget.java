package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;

import org.jspecify.annotations.NullMarked;

import java.util.function.Predicate;

/**
 * Shared contract for named, bounded top-container targets ({@link SlotSpec} and
 * {@link SlotRegion}) carrying an input-acceptance predicate over {@link ContainerAction}s.
 */
@NullMarked
public interface InteractiveTarget extends SlotTarget {
    String name();

    Predicate<ContainerAction> acceptedInputs();

    boolean contains(int slotIndex, int containerSize);

    default boolean acceptsAction(ContainerAction action) {
        return acceptedInputs().test(action);
    }

    default boolean accepts(ContainerInteraction interaction) {
        return !interaction.doubleClickBurst()
                && acceptsAction(interaction.action())
                && matches(interaction);
    }
}
