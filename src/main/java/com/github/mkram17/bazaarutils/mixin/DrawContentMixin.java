package com.github.mkram17.bazaarutils.mixin;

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

//used to change stack size String
@Mixin(GuiGraphicsExtractor.class)
public abstract class DrawContentMixin {

    @Unique
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DrawContentMixin.class);

    @ModifyVariable(
            method = "itemCount",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true)
    private String modifyStackCountString(String text, Font textRenderer, ItemStack stack, int x, int y) {
        ItemStack effective = VisualItemAccessorKt.getVisualItem(stack);
        if (effective == null) effective = stack;
        String customData = effective.get(CustomDataComponents.CUSTOM_SIZE);

        if (customData != null) {
            if (!hasDigit(customData)) {
                return customData;
            }

            double dataSize;
            try {
                dataSize = Double.parseDouble(customData);
            } catch (NumberFormatException exception) {
                LOG.warnOnce("invalid-custom-size:" + customData, "Non-numeric CUSTOM_SIZE value '{}'; displaying raw text", customData);

                return customData;
            }

            if (dataSize >= 1_000_000) {
                return (((long) dataSize) / 1_000_000) + "m";
            }
            if (dataSize >= 1_000) {
                return (((long) dataSize) / 1_000) + "k";
            }

            return customData;
        }

        return text;
    }

    private static boolean hasDigit(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isDigit(text.charAt(i))) return true;
        }

        return false;
    }
}
