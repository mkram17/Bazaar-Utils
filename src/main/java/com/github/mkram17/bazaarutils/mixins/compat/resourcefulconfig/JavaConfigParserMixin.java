package com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.common.loader.JavaConfigParser;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedButtonElement;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedSeparator;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObservableEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

/**
 * Captures backing {@link Field} and {@code @ConfigObject} owner metadata during ResourcefulConfig's
 * parse pass for element types that discard their {@link Field} ({@link ParsedSeparator},
 * {@link ParsedButtonElement}, and {@link ParsedObservableEntry}).
 */
@Mixin(value = JavaConfigParser.class, remap = false)
public abstract class JavaConfigParserMixin {

    /**
     * Holds the current {@code @ConfigObject} owner instance for the duration of
     * {@code populateObjectEntryElements}. Unbound outside that scope (top-level static fields).
     */
    @Unique
    private static final ScopedValue<Object> bazaarutils$objectScope = ScopedValue.newInstance();

    @WrapMethod(method = "populateObjectEntryElements")
    private static void bazaarutils$wrapObjectScope(@NotNull Object instance, @NotNull List<ResourcefulConfigElement> elements, @NotNull Operation<Void> original) {
        ScopedValue.where(bazaarutils$objectScope, instance)
                .run(() -> original.call(instance, elements));
    }

    /**
     * Intercepts {@code ParsedSeparator.of} inside {@code populateObjectEntryElements}
     * (instance fields of a {@code @ConfigObject}). Owner comes from {@link #bazaarutils$objectScope}.
     */
    @WrapOperation(
            method = "populateObjectEntryElements",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;"
            )
    )
    private static @NotNull ParsedSeparator bazaarutils$captureObjectSeparator(@NotNull Field field, @NotNull Operation<ParsedSeparator> original) {
        ParsedSeparator separator = original.call(field);
        ConfigElementFieldStore.put(separator, field, bazaarutils$currentObjectOwner());

        return separator;
    }

    /**
     * Intercepts {@code ParsedSeparator.of} inside the top-level/category
     * {@code populateEntries}. These are always static config fields — owner is empty.
     */
    @WrapOperation(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;"
            )
    )
    private static @NotNull ParsedSeparator bazaarutils$captureStaticSeparator(@NotNull Field field, @NotNull Operation<ParsedSeparator> original) {
        ParsedSeparator separator = original.call(field);
        ConfigElementFieldStore.put(separator, field, Optional.empty());

        return separator;
    }

    /** Config buttons are static fields, and their parsed elements do not retain the field. */
    @WrapOperation(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;"
            )
    )
    private static @NotNull ParsedButtonElement bazaarutils$captureStaticButton(@NotNull Field field, @NotNull Operation<ParsedButtonElement> original) {
        ParsedButtonElement button = original.call(field);
        ConfigElementFieldStore.put(button, field, Optional.empty());

        return button;
    }

    /** {@code ParsedObservableEntry} is not a {@code ResourcefulConfigFieldBackedValueEntry}; capture its field for {@code @ShowIf}. */
    @WrapOperation(
            method = "populateObjectEntryElements",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;of(Lcom/teamresourceful/resourcefulconfig/api/types/options/EntryType;Ljava/lang/reflect/Field;Ljava/lang/Object;)Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;"
            )
    )
    private static @NotNull ParsedObservableEntry bazaarutils$captureObjectObservable(
            @NotNull EntryType type,
            @NotNull Field field,
            @Nullable Object instance,
            @NotNull Operation<ParsedObservableEntry> original
    ) {
        ParsedObservableEntry entry = original.call(type, field, instance);
        Optional<Object> owner = Optional.ofNullable(instance);
        ConfigElementFieldStore.put(entry, field, owner);

        return entry;
    }

    /** Captures static {@code Observable} fields for {@code @ShowIf} evaluation. */
    @WrapOperation(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;of(Lcom/teamresourceful/resourcefulconfig/api/types/options/EntryType;Ljava/lang/reflect/Field;Ljava/lang/Object;)Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;"
            )
    )
    private static @NotNull ParsedObservableEntry bazaarutils$captureStaticObservable(
            @NotNull EntryType type,
            @NotNull Field field,
            @NotNull Object instance,
            @NotNull Operation<ParsedObservableEntry> original
    ) {
        ParsedObservableEntry entry = original.call(type, field, instance);
        ConfigElementFieldStore.put(entry, field, Optional.empty());

        return entry;
    }

    @Unique
    private static @NotNull Optional<Object> bazaarutils$currentObjectOwner() {
        return bazaarutils$objectScope.isBound()
                ? Optional.ofNullable(bazaarutils$objectScope.get())
                : Optional.empty();
    }
}
