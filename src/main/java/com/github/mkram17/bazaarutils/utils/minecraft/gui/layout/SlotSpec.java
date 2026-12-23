package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerInteraction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerQuery;
import net.minecraft.world.Container;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Typed specification for a named interactive slot (or narrow slot range) inside a top container.
 *
 * <p>Combines a {@link SlotAddress}, a {@link ContainerQuery} item filter, and an input-acceptance
 * predicate over {@link ContainerAction}s, implementing {@link SlotTarget} for O(1) click matching.
 */
public record SlotSpec(
        @NotNull String name,
        @NotNull SlotAddress address,
        @NotNull UnaryOperator<ContainerQuery> filter,
        @NotNull Predicate<ContainerAction> acceptedInputs
) implements InteractiveTarget {

    public static @NotNull SlotSpec of(
            @NotNull String name,
            @NotNull SlotAddress address,
            @NotNull UnaryOperator<ContainerQuery> filter,
            @NotNull Predicate<ContainerAction> acceptedInputs) {
        return new SlotSpec(name, address, filter, acceptedInputs);
    }

    @Override
    public boolean contains(int slotIndex, int containerSize) {
        return address.contains(slotIndex, containerSize);
    }

    @Override
    public boolean matches(@NotNull ContainerInteraction interaction) {
        if (!interaction.zone().isTopContainer() || interaction.slot() == null) return false;
        Container container = interaction.slot().container;
        int slotIndex = interaction.slot().getContainerSlot();
        return address.contains(slotIndex, container.getContainerSize())
                && query(container).matchesStack(interaction.item());
    }

    public @NotNull ContainerQuery query(@NotNull Container container) {
        return filter.apply(address.query(container));
    }

    public @NotNull Optional<ItemInfo> resolve(@NotNull Container container) {
        return query(container).first(container).filter(info -> !info.isEmpty());
    }

    public boolean matches(@NotNull Container container, int slotIndex) {
        return address.contains(slotIndex, container.getContainerSize())
                && query(container).matchesStack(container.getItem(slotIndex));
    }
}
