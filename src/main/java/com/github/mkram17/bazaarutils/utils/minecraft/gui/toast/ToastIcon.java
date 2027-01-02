package com.github.mkram17.bazaarutils.utils.minecraft.gui.toast;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Closed sum type describing the leading visual icon rendered inside a toast.
 */
@NullMarked
public sealed interface ToastIcon extends Describable
        permits ToastIcon.None, ToastIcon.Item, ToastIcon.Sprite, ToastIcon.Custom {

    int DEFAULT_SIZE = 16;

    None NONE = new None();

    int width();

    int height();

    void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs);

    default boolean isPresent() {
        return width() > 0 && height() > 0;
    }

    static None none() {
        return NONE;
    }

    static ToastIcon of(@Nullable ItemRef ref) {
        return ref == null ? NONE : new Item(ref);
    }

    static ToastIcon of(@Nullable ItemStackTemplate template) {
        return template == null ? NONE : new Item(ItemRef.of(template));
    }

    static ToastIcon of(@Nullable ItemStack stack) {
        return (stack == null || stack.isEmpty()) ? NONE : new Item(ItemRef.of(stack));
    }

    static ToastIcon byItemId(@Nullable String skyblockItemId) {
        return (skyblockItemId == null || skyblockItemId.isBlank()) ? NONE : new Item(ItemRef.of(skyblockItemId));
    }

    static Sprite sprite(Identifier sprite) {
        return new Sprite(sprite, DEFAULT_SIZE, DEFAULT_SIZE);
    }

    static Sprite sprite(Identifier sprite, int width, int height) {
        return new Sprite(sprite, width, height);
    }

    static Custom custom(
            String description,
            int width,
            int height,
            Renderer renderer
    ) {
        return new Custom(description, width, height, renderer);
    }

    @FunctionalInterface
    interface Renderer {
        void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs);
    }

    record None() implements ToastIcon {
        @Override
        public int width() {
            return 0;
        }

        @Override
        public int height() {
            return 0;
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs) {}

        @Override
        public String describe() {
            return "none";
        }
    }

    record Item(ItemRef ref) implements ToastIcon {

        @Override
        public int width() {
            return DEFAULT_SIZE;
        }

        @Override
        public int height() {
            return DEFAULT_SIZE;
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs) {
            ref.resolveStack().ifPresent(stack -> {
                if (!stack.isEmpty()) {
                    graphics.fakeItem(stack, x, y);
                }
            });
        }

        @Override
        public String describe() {
            return switch (ref) {
                case ItemRef.Direct(ItemStackTemplate template) -> "item(" + template.item() + ")";
                case ItemRef.ById(var id) -> "item(" + id.get() + ")";
                case ItemRef.Stateful<?> ignored -> "item(stateful)";
            };
        }
    }

    record Sprite(Identifier sprite, int width, int height) implements ToastIcon {
        public Sprite {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Sprite dimensions must be positive");
            }
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs) {
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, sprite, x, y, width, height);
        }

        @Override
        public String describe() {
            return "sprite(" + sprite + ")";
        }
    }

    record Custom(
            String description,
            int width,
            int height,
            Renderer renderer
    ) implements ToastIcon {
        public Custom {
            if (width <= 0 || height <= 0) {
                throw new IllegalArgumentException("Custom icon dimensions must be positive");
            }
        }

        @Override
        public void render(GuiGraphicsExtractor graphics, int x, int y, long elapsedMs) {
            renderer.render(graphics, x, y, elapsedMs);
        }

        @Override
        public String describe() {
            return "custom(" + description + ")";
        }
    }
}
