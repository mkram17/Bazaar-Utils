package com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Supplier;

/**
 * Renders a vertically stacked column of {@link Component} lines supplied on demand.
 *
 * <p>Skips rendering when the list is empty, allowing overlays with dynamic row counts to
 * register a single widget and grow or shrink cleanly while a screen stays open. Measured line
 * widths for centered/right alignment are cached by list reference identity so memoized
 * suppliers incur a single reference check per frame.
 */
@NullMarked
public class TextColumnWidget extends AbstractWidget implements BazaarUtilsWidget {
    private final int lineHeight;
    private final Supplier<List<Component>> lines;
    private final TextAlignment alignment;
    private CachedWidths cachedWidths = CachedWidths.EMPTY;

    public TextColumnWidget(
            int x,
            int y,
            int width,
            int lineHeight,
            Supplier<List<Component>> lines,
            TextAlignment alignment
    ) {
        super(x, y, width, lineHeight, Component.empty());
        this.lineHeight = lineHeight;
        this.lines = lines;
        this.alignment = alignment;
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        List<Component> current = lines.get();
        if (current.isEmpty()) return;

        Font textRenderer = Minecraft.getInstance().font;
        int[] widths = alignment.needsWidth()
                ? (this.cachedWidths = this.cachedWidths.resolve(textRenderer, current)).widths()
                : null;

        int baseX = this.getX();
        int baseY = this.getY();
        int yOffset = (lineHeight - textRenderer.lineHeight) / 2;

        for (int i = 0; i < current.size(); i++) {
            Component line = current.get(i);
            int textX = widths != null ? alignment.alignX(baseX, this.width, widths[i]) : baseX;
            int textY = baseY + i * lineHeight + yOffset;
            graphics.text(textRenderer, line, textX, textY, 0xFFFFFFFF, false);
        }
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput builder) {}

    private record CachedWidths(@Nullable List<Component> source, @Nullable Font font, int[] widths) {
        private static final int[] EMPTY_WIDTHS = new int[0];
        static final CachedWidths EMPTY = new CachedWidths(null, null, EMPTY_WIDTHS);

        CachedWidths resolve(Font nextFont, List<Component> nextSource) {
            if (nextSource == source && nextFont == font) {
                return this;
            }

            int[] measured = new int[nextSource.size()];
            for (int i = 0; i < nextSource.size(); i++) {
                measured[i] = nextFont.width(nextSource.get(i));
            }

            return new CachedWidths(nextSource, nextFont, measured);
        }
    }
}
