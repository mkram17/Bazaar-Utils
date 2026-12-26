package com.github.mkram17.bazaarutils.mixin;

import com.github.mkram17.bazaarutils.utils.bazaar.market.AbbreviationScale;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;
import org.jetbrains.annotations.NotNull;

//used to change stack size String
@Mixin(GuiGraphicsExtractor.class)
public abstract class DrawContentMixin {

    @Unique
    private static final BazaarUtilsLogger bazaarutils$log = BazaarUtilsLogger.of(DrawContentMixin.class);

    @ModifyVariable(
            method = "itemCount",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true)
    private @NotNull String bazaarutils$modifyStackCountString(@NotNull String text, @NotNull Font textRenderer, @NotNull ItemStack stack, int x, int y) {
        ItemStack effective = VisualItemAccessorKt.getVisualItem(stack);
        if (effective == null) effective = stack;
        String customData = effective.get(CustomDataComponents.CUSTOM_SIZE);

        if (customData != null) {
            if (!bazaarutils$isPlainNumber(customData)) {
                return customData;
            }

            double dataSize;
            try {
                dataSize = Double.parseDouble(customData);
            } catch (NumberFormatException exception) {
                bazaarutils$log.warnOnce("invalid-custom-size:" + customData, "Non-numeric CUSTOM_SIZE value '{}'; displaying raw text", customData);

                return customData;
            }

            if (dataSize >= AbbreviationScale.THOUSAND.divisor()) {
                AbbreviationScale scale = AbbreviationScale.forMagnitude(dataSize);
                return (((long) dataSize) / scale.divisor()) + String.valueOf(Character.toLowerCase(scale.suffix()));
            }

            return customData;
        }

        return text;
    }

    @Unique
    private static boolean bazaarutils$isPlainNumber(@NotNull String text) {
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
