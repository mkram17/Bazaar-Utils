package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Typed 1:1 layout contract pairing a concrete {@link ScreenType} with its container
 * ({@link ContainerLayout}) or sign ({@link SignLayout}) descriptor.
 */
public sealed interface ScreenLayout<T extends Enum<T> & ScreenType> permits ContainerLayout, SignLayout {
    @NotNull T getScreen();

    default boolean matches(@Nullable ScreenContext context) {
        return context != null && context.is(getScreen());
    }
}
