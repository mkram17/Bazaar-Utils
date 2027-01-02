package com.github.mkram17.bazaarutils.config.util.api;

import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
public sealed interface ValueElement permits ItemElement, SlotElement, SoundElement {
    ResourcefulConfigValueEntry valueEntry();

    default Component title() {
        return valueEntry().options().title().toComponent();
    }

    default Component description() {
        return valueEntry().options().comment().toComponent();
    }
}
