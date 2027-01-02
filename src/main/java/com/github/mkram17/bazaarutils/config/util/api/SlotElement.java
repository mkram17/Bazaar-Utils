package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;

import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record SlotElement(
        ResourcefulConfigValueEntry valueEntry,
        int rows,
        int cols,
        SlotProvider provider
) implements ValueElement {
    public static @Nullable SlotElement wrap(ResourcefulConfigElement element) {
        if (!(element instanceof ResourcefulConfigEntryElement entryElement)
                || !(entryElement.entry() instanceof ResourcefulConfigFieldBackedValueEntry backed)
                || backed.type() != EntryType.INTEGER) {
            return null;
        }

        ContainerSlot options = backed.field().getAnnotation(ContainerSlot.class);
        if (options == null) return null;

        return new SlotElement(backed, options.rows(), options.cols(), SlotProviders.get(options.provider()));
    }

    public int totalSlots() {
        return rows * cols;
    }
}
