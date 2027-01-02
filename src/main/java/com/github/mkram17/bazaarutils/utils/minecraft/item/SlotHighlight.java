package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;

import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.OptionalInt;

/**
 * Sub-interface for modifiers whose only visual effect is colourizing the slot.
 * Implementors provide a single color via {@link #highlightColor} and declare
 * which layer to paint via {@link #getHighlightStyle()}.
 */
@NullMarked
public interface SlotHighlight extends AbstractItemModifier {
    enum HighlightStyle implements TranslatableEnum {
        BACKGROUND,
        FOREGROUND,
        BORDER;

        @Override
        public String translationPrefix() {
            return "bazaarutils.highlight.style";
        }
    }

    @Override
    default ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.NAME_PREFIX;
    }

    OptionalInt highlightColor(ItemStack stack, @Nullable Slot slot);

    HighlightStyle getHighlightStyle();

    @Override
    default OptionalInt backgroundColor(ItemStack stack, @Nullable Slot slot) {
        return getHighlightStyle() == HighlightStyle.BACKGROUND ? highlightColor(stack, slot) : OptionalInt.empty();
    }

    @Override
    default OptionalInt foregroundColor(ItemStack stack, @Nullable Slot slot) {
        return getHighlightStyle() == HighlightStyle.FOREGROUND ? highlightColor(stack, slot) : OptionalInt.empty();
    }

    @Override
    default OptionalInt borderColor(ItemStack stack, @Nullable Slot slot) {
        return getHighlightStyle() == HighlightStyle.BORDER ? highlightColor(stack, slot) : OptionalInt.empty();
    }
}
