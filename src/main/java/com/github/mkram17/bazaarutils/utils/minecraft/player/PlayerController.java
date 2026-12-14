package com.github.mkram17.bazaarutils.utils.minecraft.player;

import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastBanner;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.toast.ToastHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.resources.sounds.AbstractSoundInstance;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.resources.sounds.TickableSoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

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

    public static void showToast(@NotNull ToastHolder holder) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        Runnable dispatch = () -> {
            if (!holder.isDeliverable()) return;
            if (client.gui == null) return;
            ToastManager toastManager = client.gui.toastManager();
            if (toastManager == null) return;

            Object token = extractToken(holder);
            if (token == null) {
                toastManager.addToast(new ToastBanner(holder));
                return;
            }

            ToastHolder toCreate = holder;
            ToastBanner existing = toastManager.getToast(ToastBanner.class, token);
            if (existing != null && existing.isActive()) {
                ToastHolder next = existing.holder().merge(holder).orElse(holder);
                if (!next.isDeliverable()) {
                    existing.dismiss();
                    return;
                }
                if (existing.apply(next, next.resetTimerOnUpdate())) {
                    return;
                }
                toCreate = next;
            }

            toastManager.addToast(new ToastBanner(toCreate));
        };

        if (client.isSameThread()) {
            dispatch.run();
        } else {
            client.execute(dispatch);
        }
    }

    public static void dismissToast(@NotNull Object token) {
        if (token == Toast.NO_TOKEN) return;
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        Runnable dismiss = () -> {
            if (client.gui == null) return;
            ToastManager toastManager = client.gui.toastManager();
            if (toastManager == null) return;

            ToastBanner existing = toastManager.getToast(ToastBanner.class, token);
            if (existing != null) {
                existing.dismiss();
            }
        };

        if (client.isSameThread()) {
            dismiss.run();
        } else {
            client.execute(dismiss);
        }
    }

    public static boolean isToastActive(@NotNull Object token) {
        if (token == Toast.NO_TOKEN) return false;
        Minecraft client = Minecraft.getInstance();
        if (client == null || !client.isSameThread() || client.gui == null) return false;
        ToastManager toastManager = client.gui.toastManager();
        if (toastManager == null) return false;
        ToastBanner active = toastManager.getToast(ToastBanner.class, token);
        return active != null && active.isActive();
    }

    private static @Nullable Object extractToken(@NotNull ToastHolder holder) {
        Object token = holder.getToken().orElse(null);
        return (token == null || token == Toast.NO_TOKEN) ? null : token;
    }

    public static void playSound(@NotNull SoundHolder holder) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> holder.resolveSound().ifPresent(soundId ->
                playSound(soundId, holder.getSoundVolume(), holder.getSoundPitch(), holder.getAudioSource())
        ));
    }

    public static void playSound(@NotNull SoundEvent sound, float volume) {
        playSound(sound.location(), volume, DEFAULT_PITCH, AudioSource.AMBIENT);
    }

    public static void playSound(@NotNull Holder<SoundEvent> soundEntry, float volume) {
        playSound(soundEntry.value().location(), volume, DEFAULT_PITCH, AudioSource.AMBIENT);
    }

    public static void playSound(@NotNull SoundEvent sound, float volume, float pitch, @NotNull AudioSource source) {
        playSound(sound.location(), volume, pitch, source);
    }

    public static void playSound(@NotNull Holder<SoundEvent> soundEntry, float volume, float pitch, @NotNull AudioSource source) {
        playSound(soundEntry.value().location(), volume, pitch, source);
    }

    public static void playSound(@NotNull Identifier soundId, float volume, float pitch, @NotNull AudioSource source) {
        boolean requiresWorld = source != AudioSource.UI;
        playSoundWithRetry(
                requiresWorld ? "sound-unavailable" : "ui-sound-unavailable",
                soundId,
                source,
                volume,
                pitch,
                requiresWorld,
                () -> createLocalInstance(soundId, source, volume, pitch),
                1
        );
    }

    /**
     * Plays a non-attenuated client preview sound immediately on the sound manager (works on the
     * title screen without an active world) and returns a cancellable {@link SoundInstance} handle so
     * callers can query {@link #isSoundActive(SoundInstance)} or cancel it via {@link #stopSound(SoundInstance)}.
     */
    public static @Nullable SoundInstance playSoundPreview(
            @NotNull Identifier soundId,
            float volume,
            float pitch,
            @NotNull AudioSource source
    ) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return null;

        SoundManager soundManager = client.getSoundManager();
        if (soundManager == null) return null;

        PreviewSoundInstance instance = new PreviewSoundInstance(soundId, source, volume, pitch);
        SoundEngine.PlayResult result = soundManager.play(instance);
        LOG.trace("Preview sound {} -> {} (source={}, volume={}, pitch={})", soundId, result, source, volume, pitch);
        return result == SoundEngine.PlayResult.NOT_STARTED ? null : instance;
    }

    public static void stopSound(@Nullable SoundInstance instance) {
        if (instance == null) return;
        if (instance instanceof PreviewSoundInstance preview) {
            preview.cancel();
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.getSoundManager() == null) return;

        client.getSoundManager().stop(instance);
    }

    public static boolean isSoundActive(@Nullable SoundInstance instance) {
        if (instance == null) return false;
        if (instance instanceof PreviewSoundInstance preview && preview.isStopped()) return false;
        Minecraft client = Minecraft.getInstance();
        return client != null && client.getSoundManager() != null && client.getSoundManager().isActive(instance);
    }

    private static @NotNull SimpleSoundInstance createLocalInstance(
            @NotNull Identifier soundId,
            @NotNull AudioSource source,
            float volume,
            float pitch
    ) {
        return new SimpleSoundInstance(
                soundId,
                source.vanilla(),
                volume,
                pitch,
                SoundInstance.createUnseededRandom(),
                false,
                0,
                SoundInstance.Attenuation.NONE,
                0.0,
                0.0,
                0.0,
                true
        );
    }

    private static void playSoundWithRetry(
            @NotNull String throttleKey,
            @NotNull Identifier soundId,
            @NotNull AudioSource source,
            float volume,
            float pitch,
            boolean requiresWorld,
            @NotNull Supplier<SimpleSoundInstance> instanceFactory,
            int attempt
    ) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            SoundManager soundManager = client.getSoundManager();
            boolean notReady = soundManager == null || (requiresWorld && (client.level == null || client.player == null));

            if (notReady) {
                if (attempt >= MAX_RETRY_ATTEMPTS) {
                    LOG.warnThrottled(throttleKey, SOUND_DROP_LOG_INTERVAL,
                            "Dropped sound {} after {} attempts (client/world not ready)", soundId, attempt);
                    return;
                }
                TickScheduler.schedule(RETRY_DELAY_TICKS,
                        () -> playSoundWithRetry(throttleKey, soundId, source, volume, pitch, requiresWorld, instanceFactory, attempt + 1));
                return;
            }

            SoundEngine.PlayResult result = soundManager.play(instanceFactory.get());
            LOG.trace("Sound {} -> {} (source={}, volume={}, pitch={})", soundId, result, source, volume, pitch);
        });
    }

    /**
     * Tickable preview handle so {@link SoundEngine} automatically re-stops late-arriving
     * asynchronous static/streaming audio buffers once {@link #cancel()} is called.
     */
    private static final class PreviewSoundInstance extends AbstractSoundInstance implements TickableSoundInstance {
        private boolean stopped;

        PreviewSoundInstance(@NotNull Identifier soundId, @NotNull AudioSource source, float volume, float pitch) {
            super(soundId, source.vanilla(), SoundInstance.createUnseededRandom());
            this.volume = volume;
            this.pitch = pitch;
            this.attenuation = SoundInstance.Attenuation.NONE;
            this.relative = true;
        }

        void cancel() {
            this.stopped = true;
        }

        @Override
        public boolean isStopped() {
            return stopped;
        }

        @Override
        public boolean canPlaySound() {
            return !stopped;
        }

        @Override
        public void tick() {}
    }
}
