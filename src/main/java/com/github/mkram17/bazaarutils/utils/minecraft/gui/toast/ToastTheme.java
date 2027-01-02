package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.core.Describable;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.TextColor;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Immutable visual chrome configuration for {@link ToastBanner}.
 *
 * <p>{@link #DEFAULT} renders clean vanilla {@code toast/now_playing} nine-sliced chrome with
 * no extra border overlays.
 */
@NullMarked
public record ToastTheme(
        Identifier backgroundSprite,
        int titleColor,
        int bodyColor,
        int minWidth,
        int maxWidth
) implements Describable {

    public static final Identifier DEFAULT_BACKGROUND_SPRITE = Identifier.withDefaultNamespace("toast/now_playing");

    public static final int DEFAULT_TITLE_COLOR = 0xFFFFFF00;
    public static final int DEFAULT_BODY_COLOR = 0xFFFFFFFF;
    public static final int DEFAULT_MIN_WIDTH = 72;
    public static final int DEFAULT_MAX_WIDTH = 240;

    public static final ToastTheme DEFAULT = new ToastTheme(
            DEFAULT_BACKGROUND_SPRITE,
            DEFAULT_TITLE_COLOR,
            DEFAULT_BODY_COLOR,
            DEFAULT_MIN_WIDTH,
            DEFAULT_MAX_WIDTH
    );

    public ToastTheme {
        if (minWidth <= 0 || maxWidth < minWidth) {
            throw new IllegalArgumentException("Invalid toast width bounds: min=" + minWidth + ", max=" + maxWidth);
        }
    }

    public ToastTheme withBackgroundSprite(Identifier sprite) {
        return new ToastTheme(sprite, titleColor, bodyColor, minWidth, maxWidth);
    }

    public ToastTheme withColors(int newTitleColor, int newBodyColor) {
        return new ToastTheme(backgroundSprite, newTitleColor, newBodyColor, minWidth, maxWidth);
    }

    public ToastTheme withWidthRange(int newMinWidth, int newMaxWidth) {
        return new ToastTheme(backgroundSprite, titleColor, bodyColor, newMinWidth, newMaxWidth);
    }

    /** Converts a {@link ChatFormatting} color into an opaque ARGB integer, falling back to {@code fallback}. */
    public static int argbOf(@Nullable ChatFormatting formatting, int fallback) {
        TextColor color = formatting != null ? TextColor.fromLegacyFormat(formatting) : null;

        return color != null ? ARGB.opaque(color.getValue()) : fallback;
    }

    @Override
    public String describe() {
        return "theme(" + backgroundSprite.getPath() + ")";
    }
}
