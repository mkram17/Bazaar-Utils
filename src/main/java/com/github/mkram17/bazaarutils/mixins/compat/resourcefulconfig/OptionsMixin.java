package com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig;

import com.github.mkram17.bazaarutils.config.util.ConfigShowIfEvaluator;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.client.components.options.Options;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Extends ResourcefulConfig's {@link ResourcefulConfigElement#isHidden()} check during
 * {@link Options#populateOptions} with Bazaar-Utils's {@code @ShowIf} condition evaluation.
 *
 * @see ConfigShowIfEvaluator
 * @see JavaConfigParserMixin
 */
@NullMarked
@Mixin(value = Options.class, remap = false)
public abstract class OptionsMixin {

    @WrapOperation(
            method = "populateOptions",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfigElement;isHidden()Z"
            )
    )
    private static boolean bazaarutils$checkHidden(
            ResourcefulConfigElement element,
            Operation<Boolean> original) {
        return original.call(element) || ConfigShowIfEvaluator.isHidden(element);
    }
}
