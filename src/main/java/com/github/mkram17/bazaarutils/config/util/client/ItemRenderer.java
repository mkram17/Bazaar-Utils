package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.ItemElement;
import com.github.mkram17.bazaarutils.config.util.client.components.options.ResetOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.ItemOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.ResolvedStringOptionWidget;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@NullMarked
public record ItemRenderer(ItemElement element) implements ResourcefulConfigElementRenderer {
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

        List<ItemStackTemplate> items = ItemsRepo.getItems(element.tag());
        Set<String> allowedIds = items.stream().map(ItemsRepo::identify).collect(Collectors.toUnmodifiableSet());

        ItemOptionWidget itemWidget = new ItemOptionWidget(items, entry::getString, entry::setString);

        ResolvedStringOptionWidget stringWidget = new ResolvedStringOptionWidget(
                entry::getString,
                rawInput -> {
                    ItemStackTemplate resolved = ItemsRepo.resolveTemplate(rawInput);
                    if (resolved == null) return false;

                    String resolvedId = ItemsRepo.identify(resolved);
                    if (!allowedIds.contains(resolvedId)) return false;

                    entry.setString(resolvedId);

                    return true;
                },
                rawId -> {
                    ItemStackTemplate resolved = ItemsRepo.resolveTemplate(rawId);
                    return resolved != null ? Util.stripFormatCodes(ItemsRepo.displayName(resolved).getString()) : rawId;
                }
        );

        List<AbstractWidget> rowWidgets = List.of(itemWidget, stringWidget);

        return List.of(
                itemWidget,
                stringWidget,
                ResetOptionWidget.forEntry(entry, rowWidgets)
        );
    }
}
