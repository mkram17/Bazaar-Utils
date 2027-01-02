package com.github.mkram17.bazaarutils.mixins.accessors;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.jspecify.annotations.NullMarked;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Exposes private sign line state and {@code setMessage} on {@link AbstractSignEditScreen}
 * for {@code SignManager} input filling and {@code SignLayout} / {@code ScreenType} inspection.
 */
@NullMarked
@Mixin(AbstractSignEditScreen.class)
public interface AbstractSignEditScreenAccessor {
    @Invoker("setMessage")
    void bazaarutils$setMessage(String message);

    @Accessor("line")
    int bazaarutils$getLine();

    @Accessor("line")
    void bazaarutils$setLine(int row);

    @Accessor("messages")
    String[] bazaarutils$getMessages();
}
