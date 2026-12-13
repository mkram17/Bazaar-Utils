package com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector;

import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.BaseWidget;
import com.teamresourceful.resourcefulconfig.client.components.base.ListWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import org.jetbrains.annotations.NotNull;

/**
 * Collapsible category section header inside the sound selector list.
 * Supports both in-list rendering and pinned sticky-header rendering at the top of the viewport.
 */
public class SoundCategoryHeader extends BaseWidget implements ListWidget.Item {
    public static final int HEIGHT = 14;
    private static final int CHEVRON_SIZE = 8;
    private static final int LEFT_PADDING = 4;
    private static final int RIGHT_PADDING = 5;

    private final String categoryKey;
    private final String categoryLabel;
    private final String countBadge;
    private final boolean collapsed;
    private final SoundListViewport viewport;
    private final Runnable onToggle;

    public SoundCategoryHeader(
            @NotNull String categoryKey,
            @NotNull String categoryLabel,
            int count,
            boolean collapsed,
            @NotNull SoundListViewport viewport,
            @NotNull Runnable onToggle
    ) {
        super(100, HEIGHT);
        this.categoryKey = categoryKey;
        this.categoryLabel = categoryLabel;
        this.countBadge = Integer.toString(count);
        this.collapsed = collapsed;
        this.viewport = viewport;
        this.onToggle = onToggle;
    }

    public @NotNull String categoryKey() {
        return categoryKey;
    }

    public boolean isCollapsed() {
        return collapsed;
    }

    @Override
    protected void extractWidgetRenderState(@NotNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (!viewport.isRowVisible(getY(), getHeight())) return;

        boolean effectivelyHovered = isHovered() && viewport.isMouseInContent(mouseX, mouseY);
        renderHeader(graphics, getX(), getY(), getWidth(), getHeight(), effectivelyHovered, false);

        if (effectivelyHovered) {
            this.applyCursor(graphics);
        }
    }

    public void renderSticky(
            @NotNull GuiGraphicsExtractor graphics,
            int x,
            int y,
            int width,
            boolean hovered
    ) {
        renderHeader(graphics, x, y, width, HEIGHT, hovered, true);
    }

    private void renderHeader(
            @NotNull GuiGraphicsExtractor graphics,
            int x,
            int y,
            int width,
            int height,
            boolean hovered,
            boolean sticky
    ) {
        int background = hovered ? 0xFF2D3138 : (sticky ? 0xFF24272D : 0xFF1F2227);
        graphics.fill(x, y, x + width, y + height, background);
        graphics.fill(x, y + height - 1, x + width, y + height, sticky ? 0x55FFFFFF : 0x26FFFFFF);

        int chevronX = x + LEFT_PADDING;
        int chevronY = y + (height - CHEVRON_SIZE) / 2;
        graphics.blitSprite(
                RenderPipelines.GUI_TEXTURED,
                collapsed ? ModSprites.CHEVRON_UP : ModSprites.CHEVRON_DOWN,
                chevronX,
                chevronY,
                CHEVRON_SIZE,
                CHEVRON_SIZE
        );

        int textY = y + (height - this.font.lineHeight) / 2;
        int labelX = chevronX + CHEVRON_SIZE + 4;
        int labelColor = hovered ? 0xFFFFFFFF : UIConstants.TEXT_TITLE;
        graphics.text(this.font, categoryLabel, labelX, textY, labelColor, false);

        int badgeWidth = this.font.width(countBadge);
        int badgeX = x + width - badgeWidth - RIGHT_PADDING;
        if (badgeX > labelX + this.font.width(categoryLabel) + 4) {
            graphics.text(this.font, countBadge, badgeX, textY, UIConstants.TEXT_PARAGRAPH, false);
        }
    }

    @Override
    public void onClick(@NotNull MouseButtonEvent event, boolean doubled) {
        onToggle.run();
    }

    @Override
    public void setItemWidth(int width) {
        this.setWidth(width);
    }

    public interface SoundListViewport {
        boolean isRowVisible(int rowY, int rowHeight);

        boolean isMouseInContent(double mouseX, double mouseY);
    }
}
