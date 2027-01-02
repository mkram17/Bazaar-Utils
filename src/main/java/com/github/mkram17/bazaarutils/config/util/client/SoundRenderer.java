package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.SoundElement;
import com.github.mkram17.bazaarutils.config.util.client.components.options.ResetOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.ResolvedStringOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.SoundOptionWidget;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundEntry;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@NullMarked
public record SoundRenderer(SoundElement element) implements ResourcefulConfigElementRenderer {
    @Override
    public Component title() {
        return element.title();
    }

    @Override
    public Component description() {
        return element.description();
    }

    @Override
    public List<AbstractWidget> widgets() {
        ResourcefulConfigValueEntry entry = element.valueEntry();
        List<SoundEntry> sounds = SoundsRepo.getEntries(element.filter());
        Set<String> allowedIds = sounds.stream()
                .map(SoundEntry::canonicalId)
                .collect(Collectors.toUnmodifiableSet());

        SoundOptionWidget selectorButton = new SoundOptionWidget(
                sounds,
                entry::getString,
                entry::setString
        );

        ResolvedStringOptionWidget stringWidget = new ResolvedStringOptionWidget(
                entry::getString,
                rawInput -> {
                    if (rawInput.isBlank()) {
                        entry.setString("");
                        return true;
                    }

                    Identifier resolved = SoundsRepo.resolve(rawInput);
                    if (resolved == null) return false;

                    String canonicalId = SoundsRepo.identify(resolved);
                    if (!allowedIds.contains(canonicalId)) return false;

                    entry.setString(canonicalId);

                    return true;
                },
                rawId -> {
                    SoundEntry soundEntry = SoundsRepo.findEntry(rawId);
                    return soundEntry != null ? soundEntry.displayLabel() : rawId;
                }
        );

        List<AbstractWidget> rowWidgets = List.of(selectorButton, stringWidget);

        return List.of(
                selectorButton,
                stringWidget,
                ResetOptionWidget.forEntry(entry, rowWidgets)
        );
    }
}
