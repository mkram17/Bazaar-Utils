package com.github.mkram17.bazaarutils.config.util.client;

import com.github.mkram17.bazaarutils.config.util.api.ValueElement;
import com.github.mkram17.bazaarutils.config.util.client.components.options.AbstractSelectorOverlay;
import com.github.mkram17.bazaarutils.config.util.client.components.options.ResetOptionWidget;

import com.teamresourceful.resourcefulconfig.api.client.ResourcefulConfigElementRenderer;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.client.UIConstants;
import com.teamresourceful.resourcefulconfig.client.components.ModSprites;
import com.teamresourceful.resourcefulconfig.client.components.base.SpriteButton;
import com.teamresourceful.resourcefulconfig.client.components.options.types.NumberOptionWidget;
import com.teamresourceful.resourcefulconfig.client.components.options.types.StringOptionWidget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.util.List;
import java.util.function.Function;

/**
 * Combinator for {@link ResourcefulConfigElementRenderer.Factory} registrations that require an
 * active SkyBlock session with bound item components. When unavailable, substitutes a read-only
 * renderer whose selector opens an inline notice overlay.
 */
@NullMarked
public final class SkyBlockElementRenderer {
    private static final Component SELECT = Component.translatable("bazaarutils.ui.selector.select");
    private static final int DISABLED_TEXT_COLOR = 0xFFA0A0A0;

    private SkyBlockElementRenderer() {}

    public static boolean isAvailable() {
        return LocationAPI.INSTANCE.isOnSkyBlock()
                && Items.AIR.builtInRegistryHolder().areComponentsBound();
    }

    public static <E extends ValueElement> ResourcefulConfigElementRenderer.Factory requiringSkyBlock(
            Function<ResourcefulConfigElement, @Nullable E> wrapper,
            Function<E, ResourcefulConfigElementRenderer> rendererFactory,
            Component notice
    ) {
        return requiringSkyBlock(wrapper, rendererFactory, SELECT, notice);
    }

    public static <E extends ValueElement> ResourcefulConfigElementRenderer.Factory requiringSkyBlock(
            Function<ResourcefulConfigElement, @Nullable E> wrapper,
            Function<E, ResourcefulConfigElementRenderer> rendererFactory,
            Component tooltip,
            Component notice
    ) {
        return element -> {
            E wrapped = wrapper.apply(element);
            if (wrapped == null) return null;
            if (isAvailable()) return rendererFactory.apply(wrapped);

            return new LockedRenderer(wrapped.valueEntry(), tooltip, notice);
        };
    }

    private record LockedRenderer(
            ResourcefulConfigValueEntry entry,
            Component tooltip,
            Component notice
    ) implements ResourcefulConfigElementRenderer {
        @Override
        public Component title() {
            return entry.options().title().toComponent();
        }

        @Override
        public Component description() {
            return entry.options().comment().toComponent();
        }

        @Override
        public List<AbstractWidget> widgets() {
            NoticeButton selectorWidget = new NoticeButton(tooltip, notice);
            AbstractWidget valueWidget = readOnlyValueWidget(entry);
            AbstractWidget resetWidget = ResetOptionWidget.forEntry(entry, List.of(selectorWidget, valueWidget));
            resetWidget.active = false;

            return List.of(selectorWidget, valueWidget, resetWidget);
        }

        private static AbstractWidget readOnlyValueWidget(ResourcefulConfigValueEntry entry) {
            return switch (entry.type()) {
                case INTEGER -> {
                    NumberOptionWidget<Integer> widget = new NumberOptionWidget<>(
                            entry::getInt,
                            value -> true,
                            Integer::parseInt,
                            NumberOptionWidget.INTEGER_FILTER
                    );
                    widget.setEditable(false);
                    widget.active = false;
                    yield widget;
                }
                default -> {
                    StringOptionWidget widget = new StringOptionWidget(entry::getString, rawInput -> true, false);
                    widget.active = false;
                    widget.setTextColor(DISABLED_TEXT_COLOR);
                    yield widget;
                }
            };
        }
    }

    private static final class NoticeButton extends SpriteButton {
        private final Component notice;

        private NoticeButton(Component tooltip, Component notice) {
            super(12, 12, 2, ModSprites.EDIT, () -> {}, tooltip);
            this.notice = notice;
        }

        @Override
        public void onPress(InputWithModifiers modifiers) {
            Minecraft.getInstance().gui.setScreen(new NoticeOverlay(this, notice));
        }
    }

    private static final class NoticeOverlay extends AbstractSelectorOverlay {
        private static final int PADDING = 6;
        private static final int SPACING = 2;

        private final AbstractWidget source;
        private final Component message;

        private NoticeOverlay(AbstractWidget source, Component message) {
            this.source = source;
            this.message = message;
        }

        @Override
        protected void init() {
            ow = this.font.width(message) + PADDING * 2;
            oh = this.font.lineHeight + PADDING * 2;

            oy = (source.getY() + source.getHeight() + SPACING + oh <= this.height)
                    ? source.getY() + source.getHeight() + SPACING
                    : Math.max(0, source.getY() - oh - SPACING);

            int centerX = source.getX() + source.getWidth() / 2;
            ox = Mth.clamp(centerX - ow / 2, 0, Math.max(0, this.width - ow));
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            graphics.centeredText(this.font, message, ox + ow / 2, oy + PADDING, UIConstants.TEXT_PARAGRAPH);
        }
    }
}
