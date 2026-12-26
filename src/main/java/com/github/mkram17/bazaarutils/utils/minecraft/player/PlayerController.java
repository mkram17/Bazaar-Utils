package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.function.Supplier;

public final class PlayerController {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PlayerController.class);

    private static final int MAX_RETRY_ATTEMPTS = 5;
    private static final int RETRY_DELAY_TICKS = 20;
    private static final float DEFAULT_PITCH = 1.0f;
    private static final Duration SOUND_DROP_LOG_INTERVAL = Duration.ofSeconds(30);

    private PlayerController() {}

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

    public static void playSound(@NotNull SoundEvent sound, float volume) {
        playSoundWithRetry(
                "sound-unavailable",
                () -> sound.location().toString(),
                () -> SimpleSoundInstance.forLocalAmbience(sound, DEFAULT_PITCH, volume),
                1
        );
    }

    public static void playSound(@NotNull Holder<SoundEvent> soundEntry, float volume) {
        playSoundWithRetry(
                "sound-holder-unavailable",
                () -> soundEntry.unwrapKey().map(Object::toString).orElse("<unregistered>"),
                () -> SimpleSoundInstance.forLocalAmbience(soundEntry.value(), DEFAULT_PITCH, volume),
                1
        );
    }

    private static void playSoundWithRetry(
            @NotNull String throttleKey,
            @NotNull Supplier<String> soundId,
            @NotNull Supplier<SimpleSoundInstance> instanceFactory,
            int attempt
    ) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.level == null || client.player == null || client.getSoundManager() == null) {
                if (attempt >= MAX_RETRY_ATTEMPTS) {
                    LOG.warnThrottled(throttleKey, SOUND_DROP_LOG_INTERVAL,
                            "Dropped sound {} after {} attempts (client/world not ready)", soundId.get(), attempt);
                    return;
                }
                TickScheduler.schedule(RETRY_DELAY_TICKS,
                        () -> playSoundWithRetry(throttleKey, soundId, instanceFactory, attempt + 1));
                return;
            }

            client.getSoundManager().play(instanceFactory.get());
        });
    }
}