package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import org.jspecify.annotations.NullMarked;

/** Origin of a dispatched container interaction. */
@NullMarked
public enum InteractionSource {
    /** Initiated by the player on an {@code AbstractContainerScreen} (mouse or keyboard). */
    USER,
    /** Dispatched programmatically by Bazaar-Utils via {@link ContainerManager}. */
    PROGRAMMATIC,
    /** Dispatched directly to {@code MultiPlayerGameMode#handleContainerInput} by an external mod. */
    EXTERNAL
}
