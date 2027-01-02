package com.github.mkram17.bazaarutils.mixins.accessors;

import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Exposes protected widget registration methods on {@link Screen} for {@code WidgetManager}.
 */
@NullMarked
@Mixin(Screen.class)
public interface ScreenAccessor {
    @Invoker("addRenderableWidget")
    <T extends GuiEventListener & Renderable & NarratableEntry> T bazaarutils$addRenderableWidget(T widget);

    @Invoker("removeWidget")
    void bazaarutils$removeWidget(GuiEventListener element);
}
