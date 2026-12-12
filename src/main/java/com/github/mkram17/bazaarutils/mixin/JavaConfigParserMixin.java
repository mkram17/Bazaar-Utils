package com.github.mkram17.bazaarutils.mixin;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.common.loader.JavaConfigParser;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedButtonElement;
import com.teamresourceful.resourcefulconfig.common.loader.elements.ParsedSeparator;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObservableEntry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;

@Mixin(value = JavaConfigParser.class, remap = false)
public class JavaConfigParserMixin {

    /**
     * Holds the current {@code @ConfigObject} owner instance for the duration of
     * {@code populateObjectEntryElements}. Empty outside that scope (top-level static fields).
     */
    @Unique
    private static final ThreadLocal<Object> OBJECT_SCOPE = new ThreadLocal<>();

    @WrapMethod(method = "populateObjectEntryElements")
    private static void wrapObjectScope(Object instance, List<ResourcefulConfigElement> elements, Operation<Void> original) {
        Object previous = OBJECT_SCOPE.get();
        OBJECT_SCOPE.set(instance);

        try {
            original.call(instance, elements);
        } finally {
            if (previous == null) OBJECT_SCOPE.remove();
            else OBJECT_SCOPE.set(previous);
        }
    }

    /**
     * Intercepts {@code ParsedSeparator.of} inside {@code populateObjectEntryElements}
     * (instance fields of a {@code @ConfigObject}). Owner comes from {@link #OBJECT_SCOPE}.
     */
    @Redirect(
            method = "populateObjectEntryElements",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;"
            )
    )
    private static ParsedSeparator captureObjectSeparator(Field field) {
        ParsedSeparator separator = ParsedSeparator.of(field);

        ConfigElementFieldStore.put(separator, field, Optional.ofNullable(OBJECT_SCOPE.get()));

        return separator;
    }

    /**
     * Intercepts {@code ParsedSeparator.of} inside the top-level/category
     * {@code populateEntries}. These are always static config fields — owner is empty.
     */
    @Redirect(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedSeparator;"
            )
    )
    private static ParsedSeparator captureStaticSeparator(Field field) {
        ParsedSeparator separator = ParsedSeparator.of(field);

        ConfigElementFieldStore.put(separator, field, Optional.empty());

        return separator;
    }

    /** Config buttons are static fields, and their parsed elements do not retain the field. */
    @Redirect(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;of(Ljava/lang/reflect/Field;)Lcom/teamresourceful/resourcefulconfig/common/loader/elements/ParsedButtonElement;"
            )
    )
    private static ParsedButtonElement captureStaticButton(Field field) {
        ParsedButtonElement button = ParsedButtonElement.of(field);

        ConfigElementFieldStore.put(button, field, Optional.empty());

        return button;
    }

    /** {@code ParsedObservableEntry} is not a {@code ResourcefulConfigFieldBackedValueEntry}; capture its field for {@code @ShowIf}. */
    @Redirect(
            method = "populateObjectEntryElements",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;of(Lcom/teamresourceful/resourcefulconfig/api/types/options/EntryType;Ljava/lang/reflect/Field;Ljava/lang/Object;)Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;"
            )
    )
    private static ParsedObservableEntry captureObjectObservable(EntryType type, Field field, Object instance) {
        ParsedObservableEntry entry = ParsedObservableEntry.of(type, field, instance);

        ConfigElementFieldStore.put(entry, field, Optional.ofNullable(instance));

        return entry;
    }

    /** Captures static {@code Observable} fields for {@code @ShowIf} evaluation. */
    @Redirect(
            method = "populateEntries(Ljava/lang/Class;Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;[Ljava/lang/Class;)Lcom/teamresourceful/resourcefulconfig/api/types/ResourcefulConfig;",
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;of(Lcom/teamresourceful/resourcefulconfig/api/types/options/EntryType;Ljava/lang/reflect/Field;Ljava/lang/Object;)Lcom/teamresourceful/resourcefulconfig/common/loader/entries/ParsedObservableEntry;"
            )
    )
    private static ParsedObservableEntry captureStaticObservable(EntryType type, Field field, Object instance) {
        ParsedObservableEntry entry = ParsedObservableEntry.of(type, field, instance);

        ConfigElementFieldStore.put(entry, field, Optional.empty());

        return entry;
    }
}
