package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;

public class PlayerController {
    public static void playSound(@NotNull SoundEvent sound, float volume) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.level == null || client.player == null || client.getSoundManager() == null) {
                Util.tickExecuteLater(20, () -> playSound(sound, volume));
                return;
            }

            SimpleSoundInstance soundInstance = SimpleSoundInstance.forLocalAmbience(sound, 1f, volume);
            client.getSoundManager().play(soundInstance);
        });
    }

    public static void playSound(@NotNull Holder<SoundEvent> soundEntry, float volume) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.getSoundManager() == null || client.level == null || client.player == null) {
                Util.logError("Failed to play sound due to null value", new Throwable());
                Util.tickExecuteLater(20, () -> playSound(soundEntry, volume));
                return;
            }

            SimpleSoundInstance soundInstance = SimpleSoundInstance.forLocalAmbience(soundEntry.value(), 1f, volume);
            client.getSoundManager().play(soundInstance);
        });
    }

    public static void runCommand(@NotNull String command) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        String normalized = command.startsWith("/") ? command.substring(1) : command;
        client.execute(() -> {
            if (client.player != null && client.player.connection != null) {
                client.player.connection.sendCommand(normalized);
            }
        });
    }
}