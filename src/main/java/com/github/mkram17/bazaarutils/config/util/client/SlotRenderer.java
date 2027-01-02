package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.SlotElement;
import com.github.mkram17.bazaarutils.config.util.client.components.options.ResetOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.SlotNumberOptionWidget;
import com.github.mkram17.bazaarutils.config.util.client.components.options.types.SlotOptionWidget;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.List;

@NullMarked
public record SlotRenderer(SlotElement element) implements ResourcefulConfigElementRenderer {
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

        SlotOptionWidget slotWidget = new SlotOptionWidget(
                element,
                entry::getInt,
                entry::setInt
        );

        SlotNumberOptionWidget numberWidget = new SlotNumberOptionWidget(element);

        List<AbstractWidget> rowWidgets = List.of(slotWidget, numberWidget);

        return List.of(
                slotWidget,
                numberWidget,
                ResetOptionWidget.forEntry(entry, rowWidgets)
        );
    }
}
