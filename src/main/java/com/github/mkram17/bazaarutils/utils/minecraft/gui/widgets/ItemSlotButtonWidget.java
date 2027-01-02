package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ImageButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.WidgetSprites;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

@NullMarked
public class ItemSlotButtonWidget extends ImageButton implements BazaarUtilsWidget {
    private final ItemStack itemStack;
    private final Supplier<? extends Component> tooltipSupplier;
    private @Nullable Component lastTooltip;

    public ItemSlotButtonWidget(
            int x,
            int y,
            int width,
            int height,
            WidgetSprites textures,
            OnPress onPress,
            @Nullable ItemStackTemplate itemTemplate,
            MutableComponent tooltip
    ) {
        this(x, y, width, height, textures, onPress, itemTemplate, () -> tooltip);
    }

    public ItemSlotButtonWidget(
            int x,
            int y,
            int width,
            int height,
            WidgetSprites textures,
            OnPress onPress,
            @Nullable ItemStackTemplate itemTemplate,
            Supplier<? extends Component> tooltipSupplier
    ) {
        super(x, y, width, height, textures, onPress, Component.empty());

        this.itemStack = itemTemplate != null ? itemTemplate.create() : ItemStack.EMPTY;
        this.tooltipSupplier = tooltipSupplier;

        refreshTooltip();
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        refreshTooltip();
        super.extractContents(graphics, mouseX, mouseY, delta);

        if (!this.itemStack.isEmpty()) {
            int itemX = getX() + (this.width - 16) / 2;
            int itemY = getY() + (this.height - 16) / 2;

            graphics.item(this.itemStack, itemX, itemY);
        }
    }

    private void refreshTooltip() {
        Component current = tooltipSupplier.get();
        if (current != lastTooltip) {
            lastTooltip = current;
            setTooltip(Tooltip.create(current));
        }
    }
}
