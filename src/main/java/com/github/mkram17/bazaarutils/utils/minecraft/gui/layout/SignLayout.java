package com.github.mkram17.bazaarutils.utils.minecraft.gui.layout;

import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

/**
 * Typed layout contract for a sign-input screen, declaring expected prompt lines and
 * reading live lines back from the active {@link AbstractSignEditScreen}.
 */
@NullMarked
public non-sealed interface SignLayout<T extends Enum<T> & ScreenType> extends ScreenLayout<T> {
    default List<String> getPromptLines() {
        return List.of();
    }

    default Optional<String[]> readLines(@Nullable ScreenContext context) {
        if (context == null || !matches(context) || !(context.screen() instanceof AbstractSignEditScreen sign)) {
            return Optional.empty();
        }

        return Optional.of(((AbstractSignEditScreenAccessor) sign).bazaarutils$getMessages());
    }
}
