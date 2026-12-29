package com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector;

import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;

import com.teamresourceful.resourcefulconfig.client.components.base.BaseWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

@NullMarked
public class ContainerCell extends BaseWidget {
    public static final int CELL_SIZE = 18;
    private static final Identifier SLOT_SPRITE = Identifier.withDefaultNamespace("container/slot");

    private final @Nullable ItemStackTemplate template;
    private final boolean selected;
    private final Runnable onSelect;

    private @Nullable ItemStack cachedStack;

    public ContainerCell(
            int x,
            int y,
            @Nullable ItemStackTemplate template,
            boolean selected,
            Runnable onSelect
    ) {
        super(CELL_SIZE, CELL_SIZE);
        setPosition(x, y);
        this.template = template;
        this.selected = selected;
        this.active = !SlotProviders.isLocked(template);
        this.onSelect = onSelect;
    }

    private @Nullable ItemStack resolveRenderStack() {
        if (template == null || !template.item().areComponentsBound()) return null;
        if (cachedStack == null) {
            cachedStack = template.create();
        }

        return cachedStack;
    }

    @Override
    protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SLOT_SPRITE, getX(), getY(), CELL_SIZE, CELL_SIZE);

        if (selected) {
            graphics.fill(getX() + 1, getY() + 1, getX() + CELL_SIZE - 1, getY() + CELL_SIZE - 1, 0x8800AA00);
        } else if (isHovered()) {
            graphics.fill(getX() + 1, getY() + 1, getX() + CELL_SIZE - 1, getY() + CELL_SIZE - 1, 0x80FFFFFF);
        }

        ItemStack stack = resolveRenderStack();
        ItemStackTemplate currentTemplate = template;
        if (stack != null && !stack.isEmpty() && currentTemplate != null) {
            graphics.item(stack, getX() + 1, getY() + 1);

            TooltipDisplay tooltipDisplay = currentTemplate.components().get(DataComponentMap.EMPTY, DataComponents.TOOLTIP_DISPLAY);
            boolean hideTooltip = tooltipDisplay != null && tooltipDisplay.hideTooltip();
            if (isHovered() && !hideTooltip) {
                graphics.setComponentTooltipForNextFrame(
                        this.font,
                        stack.getTooltipLines(Item.TooltipContext.EMPTY, null, TooltipFlag.NORMAL),
                        mouseX, mouseY
                );
            }
        }

        applyCursor(graphics);
    }

    @Override
    public void onClick(MouseButtonEvent event, boolean doubled) {
        onSelect.run();
    }
}
