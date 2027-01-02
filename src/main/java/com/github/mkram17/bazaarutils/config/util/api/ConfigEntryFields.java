package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;

import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Field;

/**
 * Non-reflective backing-field lookup shared across custom ResourcefulConfig elements.
 * Supports both standard {@link ResourcefulConfigFieldBackedValueEntry} fields and
 * {@code Observable<T>} entries captured in {@link ConfigElementFieldStore}.
 */
@NullMarked
public final class ConfigEntryFields {
    private ConfigEntryFields() {}

    public static @Nullable Field resolveField(ResourcefulConfigEntryElement element) {
        if (element.entry() instanceof ResourcefulConfigFieldBackedValueEntry backed) {
            return backed.field();
        }

        return ConfigElementFieldStore.get(element.entry())
                .map(ConfigElementFieldStore.Context::field)
                .orElse(null);
    }
}
