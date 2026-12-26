package com.github.mkram17.bazaarutils.config.util.client.components.options.types.selector;

import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundEntry;
import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.BaseWidget;
import com.teamresourceful.resourcefulconfig.client.components.base.ListWidget;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

public class SoundCell extends BaseWidget implements ListWidget.Item {
    public static final int HEIGHT = 16;
    private static final int PLAY_ZONE_WIDTH = 16;
    private static final int DIVIDER_GAP = 4;
    private static final int RIGHT_PADDING = 4;
    private static final int CHECK_ICON_SIZE = 8;

    private static final Component PREVIEW_TOOLTIP = Component.translatable("bazaarutils.rconfig.ui.constant.preview_sound");
    private static final Component STOP_TOOLTIP = Component.translatable("bazaarutils.rconfig.ui.constant.stop_preview");

    private final SoundEntry sound;
    private final boolean selected;
    private final SoundCategoryHeader.SoundListViewport viewport;
    private final BooleanSupplier isPlaying;
    private final Runnable onPreview;
    private final Runnable onSelect;

    public SoundCell(
            @NotNull SoundEntry sound,
            boolean selected,
            @NotNull SoundCategoryHeader.SoundListViewport viewport,
            @NotNull BooleanSupplier isPlaying,
            @NotNull Runnable onPreview,
            @NotNull Runnable onSelect
    ) {
        super(100, HEIGHT);
        this.sound = sound;
        this.selected = selected;
        this.viewport = viewport;
        this.isPlaying = isPlaying;
        this.onPreview = onPreview;
        this.onSelect = onSelect;
    }

    @Override
    protected void extractWidgetRenderState(@NotNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (!viewport.isRowVisible(getY(), getHeight())) return;

        boolean playing = isPlaying.getAsBoolean();
        boolean effectivelyHovered = isHovered() && viewport.isMouseInContent(mouseX, mouseY);
        boolean overPlay = effectivelyHovered && (mouseX - getX()) < PLAY_ZONE_WIDTH;

        if (selected) {
            graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0x3855FF55);
        }

        if (effectivelyHovered) {
            if (overPlay) {
                graphics.fill(getX(), getY(), getX() + PLAY_ZONE_WIDTH, getY() + getHeight(), 0x38FFD166);
                graphics.fill(getX() + PLAY_ZONE_WIDTH, getY(), getX() + getWidth(), getY() + getHeight(), 0x22FFFFFF);
            } else {
                graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), 0x28FFFFFF);
            }
        } else if (playing) {
            graphics.fill(getX(), getY(), getX() + PLAY_ZONE_WIDTH, getY() + getHeight(), 0x28FFD166);
        }

        // Subtle vertical divider separating the preview zone from the selection row
        graphics.fill(getX() + PLAY_ZONE_WIDTH - 1, getY() + 3, getX() + PLAY_ZONE_WIDTH, getY() + getHeight() - 3, 0x33FFFFFF);

        int textY = getY() + (getHeight() - this.font.lineHeight) / 2;

        String glyph = playing ? "■" : "▶";
        int glyphColor = playing ? 0xFFFFD166 : (overPlay ? UIConstants.TEXT_TITLE : 0xFF9EA2A8);
        int glyphX = getX() + (PLAY_ZONE_WIDTH - this.font.width(glyph)) / 2 + (playing ? 0 : 1);
        graphics.text(this.font, glyph, glyphX, textY, glyphColor, false);

        int labelLeft = getX() + PLAY_ZONE_WIDTH + DIVIDER_GAP;
        int reservedRight = selected ? (CHECK_ICON_SIZE + RIGHT_PADDING * 2) : RIGHT_PADDING;
        int labelRight = Math.max(labelLeft, getX() + getWidth() - reservedRight);
        int labelColor = selected ? UIConstants.TEXT_TITLE : 0xFFE0E0E0;

        graphics.textRendererForWidget(this, GuiGraphicsExtractor.HoveredTextEffects.NONE)
                .acceptScrollingWithDefaultCenter(
                        Component.literal(sound.shortLabel()).withColor(labelColor),
                        labelLeft,
                        labelRight,
                        getY() + 1,
                        getY() + getHeight() - 1
                );

        if (selected) {
            int checkX = getX() + getWidth() - CHECK_ICON_SIZE - RIGHT_PADDING;
            int checkY = getY() + (getHeight() - CHECK_ICON_SIZE) / 2;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, ModSprites.CHECK, checkX, checkY, CHECK_ICON_SIZE, CHECK_ICON_SIZE);
        }

        if (effectivelyHovered) {
            if (overPlay) {
                graphics.setComponentTooltipForNextFrame(
                        this.font,
                        List.of(playing ? STOP_TOOLTIP : PREVIEW_TOOLTIP),
                        mouseX,
                        mouseY
                );
            } else {
                List<Component> tooltip = new ArrayList<>(2);
                tooltip.add(Component.literal(sound.canonicalId()).withColor(UIConstants.TEXT_TITLE));
                if (sound.subtitle() != null) {
                    tooltip.add(sound.subtitle().copy().withColor(UIConstants.TEXT_PARAGRAPH));
                }
                graphics.setComponentTooltipForNextFrame(this.font, tooltip, mouseX, mouseY);
            }
            this.applyCursor(graphics);
        }
    }

    @Override
    public void onClick(@NotNull MouseButtonEvent event, boolean doubled) {
        if (event.x() - getX() < PLAY_ZONE_WIDTH) {
            onPreview.run();
        } else {
            onSelect.run();
        }
    }

    @Override
    public void playDownSound(@NotNull net.minecraft.client.sounds.SoundManager soundManager) {
        // Suppress the default UI button click sound so it does not overlap sound previews.
    }

    @Override
    public void setItemWidth(int width) {
        this.setWidth(width);
    }
}
