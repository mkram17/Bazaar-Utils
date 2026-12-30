package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

public final class ScreenContext {
    private final @NotNull Screen screen;

    private final @Nullable ScreenType type;

    public ScreenContext(@NotNull Screen screen, @Nullable ScreenType type) {
        this.screen = screen;
        this.type = type;
    }

    public @NotNull Screen screen() {
        return screen;
    }

    public @NotNull String id() {
        return idOf(screen);
    }

    public static @NotNull String idOf(@NotNull Screen screen) {
        return String.format("%08x", System.identityHashCode(screen));
    }

    public @NotNull Optional<ScreenType> type() {
        return Optional.ofNullable(type);
    }

    public boolean is(@NotNull ScreenType wanted) {
        if (type == null) return false;

        return wanted.includes(type);
    }

    public <T extends Screen> @NotNull Optional<T> as(@NotNull Class<T> type) {
        return type.isInstance(screen)
                ? Optional.of(type.cast(screen))
                : Optional.empty();
    }

    public <T extends Screen> @NotNull Optional<T> asIf(@NotNull ScreenType wanted, @NotNull Class<T> screenClass) {
        if (!is(wanted)) return Optional.empty();

        return as(screenClass);
    }

    public boolean isAnyOf(@NotNull ScreenType... wanted) {
        if (type == null) return false;

        for (ScreenType w : wanted) {
            if (is(w)) return true;
        }

        return false;
    }
}