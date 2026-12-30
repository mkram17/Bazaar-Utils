package com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.common.loader.JavaConfigParser;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedButtonElement;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedSeparator;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObservableEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

/**
 * Captures declaring {@link Class}/{@link Field} and {@code @ConfigObject} owner metadata during
 * ResourcefulConfig's parse pass for runtime types that discard them ({@link ResourcefulConfig},
 * {@link ParsedSeparator}, {@link ParsedButtonElement}, and {@link ParsedObservableEntry}).
 *
 * @see ConfigElementFieldStore
 * @see OptionsMixin
 */
@NullMarked
@Mixin(value = JavaConfigParser.class, remap = false)
public abstract class JavaConfigParserMixin {
    @Inject(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At("HEAD")
    )
    private static <T extends ResourcefulConfig> void bazaarutils$captureCategoryClass(
            Class<?> clazz,
            T config,
            Class<?>[] categories,
            CallbackInfoReturnable<T> cir) {
        ConfigElementFieldStore.put(config, clazz, Optional.empty());
    }

    @WrapMethod(method = "populateObjectEntryElements")
    private static void bazaarutils$wrapObjectScope(
            Object instance,
            List<ResourcefulConfigElement> elements,
            Operation<@Nullable Void> original) {
        ConfigElementFieldStore.withOwner(instance, () -> original.call(instance, elements));
    }

    @WrapOperation(
            method = {"populateObjectEntryElements", "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;"},
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;"
            )
    )
    private static ParsedSeparator bazaarutils$captureSeparator(
            Field field,
            Operation<ParsedSeparator> original) {
        ParsedSeparator separator = original.call(field);

        ConfigElementFieldStore.putScoped(separator, field);

        return separator;
    }

    @WrapOperation(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;"
            )
    )
    private static ParsedButtonElement bazaarutils$captureButton(
            Field field,
            Operation<ParsedButtonElement> original) {
        ParsedButtonElement button = original.call(field);

        ConfigElementFieldStore.putScoped(button, field);

        return button;
    }

    @WrapOperation(
            method = {"populateObjectEntryElements", "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;"},
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;of(Lcom/teamresourceful/resourcefulconfig/api/types/options/EntryType;Ljava/lang/reflect/Field;Ljava/lang/Object;)Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;"
            )
    )
    private static ParsedObservableEntry bazaarutils$captureObservable(
            EntryType type,
            Field field,
            @Nullable Object instance,
            Operation<ParsedObservableEntry> original) {
        ParsedObservableEntry entry = original.call(type, field, instance);

        ConfigElementFieldStore.putScoped(entry, field);

        return entry;
    }
}
