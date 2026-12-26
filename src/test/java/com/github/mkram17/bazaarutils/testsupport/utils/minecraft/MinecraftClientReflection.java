package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.NonNullList;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;

/** Shared reflection helpers for assigning {@code public final} Minecraft client fields on Mockito mocks. */
public final class MinecraftClientReflection {
    private MinecraftClientReflection() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void setClientGui(@NotNull Minecraft target, @Nullable Gui targetGui) {
        setPublicField(Minecraft.class, "gui", target, targetGui);
    }

    public static void setPlayerConnection(@NotNull LocalPlayer target, @Nullable ClientPacketListener listener) {
        setPublicField(LocalPlayer.class, "connection", target, listener);
    }

    public static void setMenuSlots(@NotNull AbstractContainerMenu target, @NotNull NonNullList<Slot> slots) {
        setPublicField(AbstractContainerMenu.class, "slots", target, slots);
    }

    public static void setMenuContainerId(@NotNull AbstractContainerMenu target, int containerId) {
        setPublicField(AbstractContainerMenu.class, "containerId", target, containerId);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static void setPublicField(
            @NotNull Class<?> owner,
            @NotNull String fieldName,
            @NotNull Object target,
            @Nullable Object value
    ) {
        try {
            Field field = owner.getField(fieldName);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(
                    "Failed to assign " + owner.getSimpleName() + "." + fieldName + " for test", exception);
        }
    }
}
