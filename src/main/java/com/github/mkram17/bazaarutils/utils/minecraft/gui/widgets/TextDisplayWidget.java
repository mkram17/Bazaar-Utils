package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Supplier;

public class TextDisplayWidget extends AbstractWidget {
    public enum Alignment {
        LEFT,
        CENTER,
        RIGHT
    }

    private final Supplier<Component> text;
    private final Alignment alignment;
    private CachedWidth cachedWidth = CachedWidth.EMPTY;

    /**
     * Resolves its text every frame. {@link WidgetManager} only rebuilds widgets on
     * {@code ContainerLoadedEvent} / {@code ScreenChangeEvent.Pre}, so a widget built from a fixed
     * {@link Component} freezes for as long as the screen stays open — use this constructor when the
     * text is derived from data that updates underneath an open screen.
     */
    public TextDisplayWidget(int x, int y, int width, int height, Supplier<Component> text, Alignment alignment) {
        super(x, y, width, height, text.get());
        this.text = text;
        this.alignment = alignment;
    }

    public TextDisplayWidget(int x, int y, int width, int height, Component text, Alignment alignment) {
        this(x, y, width, height, () -> text, alignment);
    }

    public TextDisplayWidget(int x, int y, int width, int height, Component text) {
        this(x, y, width, height, text, Alignment.LEFT);
    }

    @Override
    public void extractWidgetRenderState(@NonNull GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        Font textRenderer = Minecraft.getInstance().font;
        Component current = text.get();

        int textY = this.getY() + (this.height - textRenderer.lineHeight) / 2;
        int textX = switch (alignment) {
            case LEFT -> this.getX();
            case CENTER -> {
                this.cachedWidth = this.cachedWidth.resolve(textRenderer, current);
                yield this.getX() + (this.width - this.cachedWidth.width()) / 2;
            }
            case RIGHT -> {
                this.cachedWidth = this.cachedWidth.resolve(textRenderer, current);
                yield this.getX() + this.width - this.cachedWidth.width();
            }
        };

        graphics.text(textRenderer, current, textX, textY, 0xFFFFFFFF, false);
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {}

    private record CachedWidth(@Nullable Component source, @Nullable Font font, int width) {
        static final CachedWidth EMPTY = new CachedWidth(null, null, 0);

        CachedWidth resolve(Font nextFont, Component nextSource) {
            if ((nextSource == source || Objects.equals(nextSource, source)) && nextFont == font) {
                return this;
            }
            return new CachedWidth(nextSource, nextFont, nextFont.width(nextSource));
        }
    }
}
