package com.github.mkram17.bazaarutils.mixins.features;

import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomSize;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Overrides the {@code String} count text passed to {@link GuiGraphicsExtractor#itemCount} when an
 * item (or its SkyblockAPI visual replacement) carries {@code CustomDataComponents.CUSTOM_SIZE},
 * preserving vanilla's exact string-based count rendering path.
 *
 * @see CustomSize
 */
@NullMarked
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiGraphicsExtractorMixin {

    @ModifyVariable(
            method = "itemCount",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private @Nullable String bazaarutils$modifyStackCountString(
            @Nullable String countText,
            Font font,
            ItemStack itemStack,
            int x,
            int y) {
        return CustomSize.resolve(itemStack, countText);
    }
}
