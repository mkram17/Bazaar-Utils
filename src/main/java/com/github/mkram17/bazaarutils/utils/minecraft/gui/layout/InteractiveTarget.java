package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import org.jetbrains.annotations.NotNull;

import java.util.function.Predicate;

/**
 * Shared contract for named, bounded top-container targets ({@link SlotSpec} and
 * {@link SlotRegion}) carrying an input-acceptance predicate over {@link ContainerAction}s.
 */
public interface InteractiveTarget extends SlotTarget {
    @NotNull String name();

    @NotNull Predicate<ContainerAction> acceptedInputs();

    boolean contains(int slotIndex, int containerSize);

    default boolean acceptsAction(@NotNull ContainerAction action) {
        return acceptedInputs().test(action);
    }

    default boolean accepts(@NotNull ContainerInteraction interaction) {
        return !interaction.doubleClickBurst()
                && acceptsAction(interaction.action())
                && matches(interaction);
    }
}
