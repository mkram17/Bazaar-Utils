package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Typed 1:1 layout contract pairing a concrete {@link ScreenType} with its container
 * ({@link ContainerLayout}) or sign ({@link SignLayout}) descriptor.
 */
@NullMarked
public sealed interface ScreenLayout<T extends Enum<T> & ScreenType> permits ContainerLayout, SignLayout {
    T getScreen();

    default boolean matches(@Nullable ScreenContext context) {
        return context != null && context.is(getScreen());
    }
}
