package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.utils.NumberScale;

import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;

/**
 * Pre-formatted stack-count overlay value for {@link CustomDataComponents#CUSTOM_SIZE}.
 *
 * <p>Numeric values are abbreviated once at patch-construction time ({@code k/m/b}) so vanilla's
 * per-frame {@code GuiGraphicsExtractor#itemCount} render hook performs only a component lookup
 * with zero parsing or string allocation.
 */
@NullMarked
public record CustomSize(String display) {
    public static CustomSize literal(String display) {
        return new CustomSize(display);
    }

    public static CustomSize of(long count) {
        return new CustomSize(NumberScale.formatCompact(count));
    }

    public static CustomSize parse(String raw) {
        if (!isPlainNumber(raw)) return new CustomSize(raw);

        double parsed = Double.parseDouble(raw);
        if (!Double.isFinite(parsed) || parsed > Long.MAX_VALUE) return new CustomSize(raw);
        if (parsed >= NumberScale.THOUSAND.divisor()) return of((long) parsed);

        return new CustomSize(raw);
    }

    public static @Nullable String resolve(ItemStack stack, @Nullable String fallback) {
        ItemStack effective = VisualItemAccessorKt.getVisualItem(stack);
        if (effective == null) {
            effective = stack;
        }

        CustomSize size = effective.get(CustomDataComponents.CUSTOM_SIZE);

        return size != null ? size.display() : fallback;
    }

    private static boolean isPlainNumber(String text) {
        if (text.isEmpty()) return false;

        boolean sawDigit = false;
        boolean sawDot = false;
        int start = (text.charAt(0) == '-' || text.charAt(0) == '+') ? 1 : 0;
        for (int index = start; index < text.length(); index++) {
            char ch = text.charAt(index);
            if (ch >= '0' && ch <= '9') {
                sawDigit = true;
            } else if (ch == '.' && !sawDot) {
                sawDot = true;
            } else {
                return false;
            }
        }

        return sawDigit;
    }
}
