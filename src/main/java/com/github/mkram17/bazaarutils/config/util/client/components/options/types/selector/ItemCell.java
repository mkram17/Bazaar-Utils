package com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector;

import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;

import java.util.function.Consumer;

@NullMarked
public class ItemCell extends ContainerCell {
    public ItemCell(int x, int y, ItemStackTemplate template, Consumer<ItemStackTemplate> onSelect) {
        super(x, y, template, false, () -> onSelect.accept(template));
    }
}
