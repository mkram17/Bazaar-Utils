package com.github.mkram17.bazaarutils.testsupport.data.bazaar.requests;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Reusable container-action input cases matching the {@code STANDARD_BUTTON} profile for capture tests. */
public record ContainerInputCase(
        @NotNull String label,
        @NotNull ContainerAction action,
        boolean burst,
        boolean expectedSubmitted
) {
    public static final @NotNull List<ContainerInputCase> STANDARD_BUTTON = List.of(
            new ContainerInputCase("RIGHT accepted", ContainerAction.RIGHT, false, true),
            new ContainerInputCase("hotbar swap accepted", new ContainerAction.Swap(new ContainerAction.SwapTarget.Hotbar(0)), false, true),
            new ContainerInputCase("DROP_ONE accepted", ContainerAction.DROP_ONE, false, true),
            new ContainerInputCase("SHIFT_LEFT rejected", ContainerAction.SHIFT_LEFT, false, false),
            new ContainerInputCase("SWAP_OFFHAND rejected", ContainerAction.SWAP_OFFHAND, false, false),
            new ContainerInputCase("DROP_STACK rejected", ContainerAction.DROP_STACK, false, false),
            new ContainerInputCase("CLONE rejected", ContainerAction.CLONE, false, false),
            new ContainerInputCase("doubleClickBurst rejected", ContainerAction.LEFT, true, false)
    );

    @Override
    public @NotNull String toString() {
        return label;
    }
}
