package com.github.mkram17.bazaarutils.config.util.client.components.options.types;

import com.github.mkram17.bazaarutils.config.util.api.SlotElement;
import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;

import com.teamresourceful.resourcefulconfig.client.components.options.types.NumberOptionWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.ResetableWidget;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;

@NullMarked
public class SlotNumberOptionWidget extends NumberOptionWidget<Integer> implements ResetableWidget {
    public SlotNumberOptionWidget(SlotElement element) {
        super(
                element.valueEntry()::getInt,
                value -> {
                    element.valueEntry().setInt(value);
                    return true;
                },
                rawInput -> {
                    int value = Integer.parseInt(rawInput);
                    int max = element.totalSlots() - 1;
                    if (value < 0 || value > max) throw new NumberFormatException();

                    ItemStackTemplate template = element.provider().getTemplate(value);
                    // Known undesirable/bug behavior:
                    // to throw NumberFormatException() will cause the input box to fallback to the last typed-in value,
                    // not the last saved/valid value. This is a implementation detail of NumberOptionWidget,
                    // and although we may override and fix it with a custom setChangedListener(...) call,
                    // it'd be better off if upstream fixes this behavior.
                    if (SlotProviders.isLocked(template)) throw new NumberFormatException();

                    return value;
                },
                NumberOptionWidget.INTEGER_FILTER
        );
    }

    @Override
    public void updateIfFocused() {
        // Never expands.
    }
}
