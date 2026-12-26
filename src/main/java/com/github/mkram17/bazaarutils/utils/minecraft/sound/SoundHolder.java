package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/**
 * Contract for any configurable sound-bearing feature, button, or config object.
 * Implementors override only the parameters they expose for customization.
 */
public interface SoundHolder {
    Identifier DEFAULT_SOUND = SoundEvents.UI_BUTTON_CLICK.value().location();
    AudioSource DEFAULT_SOURCE = AudioSource.AMBIENT;
    float DEFAULT_VOLUME = 0.25f;
    float DEFAULT_PITCH = 1.0f;

    SoundRef getSoundRef();

    default @NotNull AudioSource getAudioSource() {
        return DEFAULT_SOURCE;
    }

    default float getSoundVolume() {
        return DEFAULT_VOLUME;
    }

    default float getSoundPitch() {
        return DEFAULT_PITCH;
    }

    /**
     * Resolves the sound identifier to play:
     * <ul>
     *   <li>{@link SoundRef.Silent} or a blank {@link SoundRef.ById} resolves to {@link Optional#empty()} (intentional silence).</li>
     *   <li>A non-blank {@link SoundRef.ById} that fails lookup logs a throttled warning and falls back to {@link #DEFAULT_SOUND}.</li>
     * </ul>
     */
    default @NotNull Optional<Identifier> resolveSound() {
        SoundRef ref = getSoundRef();
        if (ref == null) return Optional.empty();
        return switch (ref) {
            case SoundRef.Silent ignored -> Optional.empty();
            case SoundRef.Direct(Identifier id) -> Optional.of(id);
            case SoundRef.ById(var rawIdSupplier) -> resolveById(rawIdSupplier.get());
        };
    }

    private static @NotNull Optional<Identifier> resolveById(@Nullable String rawId) {
        if (rawId == null || rawId.isBlank()) return Optional.empty();
        return Optional.of(SoundsRepo.resolveOrDefault(rawId, DEFAULT_SOUND));
    }
}
