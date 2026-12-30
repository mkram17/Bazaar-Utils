package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.api.annotations.SoundTag;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;

import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public record SoundElement(
        ResourcefulConfigValueEntry valueEntry,
        SoundsRepo.SoundFilter filter
) implements ValueElement {
    public static @Nullable SoundElement wrap(ResourcefulConfigElement element) {
        if (!(element instanceof ResourcefulConfigEntryElement entryElement)
                || !(entryElement.entry() instanceof ResourcefulConfigFieldBackedValueEntry backed)
                || backed.type() != EntryType.STRING) {
            return null;
        }

        SoundTag annotation = backed.field().getAnnotation(SoundTag.class);
        String[] rawTags = annotation != null ? annotation.value() : new String[0];

        return new SoundElement(backed, SoundsRepo.SoundFilter.parse(rawTags));
    }
}
