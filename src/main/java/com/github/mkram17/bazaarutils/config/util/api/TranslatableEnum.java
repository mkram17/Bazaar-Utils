package com.github.mkram17.bazaarutils.config.util.api;

import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Shared contract for config-facing enums combining {@link StringRepresentable} wire keys with
 * ResourcefulConfig {@link Translatable} labels (and optional tooltips).
 */
public interface TranslatableEnum extends StringRepresentable, Translatable {
    @NotNull String name();

    /** Dot-separated translation key prefix excluding the trailing {@code .<name>.label} segment. */
    @NotNull String translationPrefix();

    @Override
    default @NotNull String getSerializedName() {
        return name().toLowerCase(Locale.ROOT);
    }

    @Override
    default @NotNull String getTranslationKey() {
        return translationPrefix() + "." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    /** Variant whose tooltip resolves from {@code <prefix>.<name>.hint}. */
    interface WithHint extends TranslatableEnum, TooltipProvider {
        @Override
        default @NotNull MutableComponent getTooltip() {
            return Component.translatable(translationPrefix() + "." + name().toLowerCase(Locale.ROOT) + ".hint");
        }
    }

    /** Variant whose tooltip reuses {@link #getTranslationKey()} ({@code <prefix>.<name>.label}). */
    interface WithLabelTooltip extends TranslatableEnum, TooltipProvider {
        @Override
        default @NotNull Component getTooltip() {
            return Component.translatable(getTranslationKey());
        }
    }
}
