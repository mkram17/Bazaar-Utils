package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ItemTag;

import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record ItemElement(
        ResourcefulConfigValueEntry valueEntry,
        String tag
) implements ValueElement {
    public static @Nullable ItemElement wrap(ResourcefulConfigElement element) {
        if (!(element instanceof ResourcefulConfigEntryElement entryElement)
                || !(entryElement.entry() instanceof ResourcefulConfigFieldBackedValueEntry backed)
                || backed.type() != EntryType.STRING) {
            return null;
        }

        ItemTag annotation = backed.field().getAnnotation(ItemTag.class);
        String tag = annotation != null ? annotation.value() : "";

        return new ItemElement(backed, tag);
    }
}
