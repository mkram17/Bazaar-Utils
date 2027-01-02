package com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigButton;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigSeparatorElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.client.components.options.Options;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.lang.reflect.Field;
import java.util.Optional;

/**
 * Extends ResourcefulConfig's {@link ResourcefulConfigElement#isHidden()} check during
 * {@link Options#populateOptions} with Bazaar-Utils's {@code @ShowIf} condition evaluation.
 *
 * @see JavaConfigParserMixin
 */
@NullMarked
@Mixin(value = Options.class, remap = false)
public abstract class OptionsMixin {

    @Unique
    private static final LoadingCache<Class<? extends ConfigCondition>, ConfigCondition> bazaarutils$conditionCache =
            CacheBuilder.newBuilder().build(CacheLoader.from(ConfigCondition::of));

    @WrapOperation(
            method = "populateOptions",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfigElement;isHidden()Z"
            )
    )
    private static boolean bazaarutils$checkHidden(ResourcefulConfigElement element, Operation<Boolean> original) {
        if (original.call(element)) return true;

        if (element instanceof ResourcefulConfigSeparatorElement || element instanceof ResourcefulConfigButton) {
            return bazaarutils$hiddenFromStore(element);
        }

        if (!(element instanceof ResourcefulConfigEntryElement entry)) return false;

        if (entry.entry() instanceof ResourcefulConfigFieldBackedValueEntry backed) {
            return bazaarutils$hiddenByCondition(backed.field(), Optional.ofNullable(backed.instance()));
        }

        return bazaarutils$hiddenFromStore(entry.entry());
    }

    @Unique
    private static boolean bazaarutils$hiddenFromStore(Object key) {
        return ConfigElementFieldStore.get(key)
                .map(context -> bazaarutils$hiddenByCondition(context.field(), context.owner()))
                .orElse(false);
    }

    @Unique
    private static boolean bazaarutils$hiddenByCondition(Field field, Optional<Object> owner) {
        ShowIf annotation = field.getAnnotation(ShowIf.class);
        if (annotation == null) return false;

        for (Class<? extends ConfigCondition> conditionClass : annotation.value()) {
            if (!bazaarutils$conditionCache.getUnchecked(conditionClass).shouldShow(owner)) return true;
        }

        return false;
    }
}
