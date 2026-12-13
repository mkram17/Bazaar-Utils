package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.utils.Describable;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Immutable value implementation of {@link SoundHolder}, useful for static defaults
 * or features that need multiple distinct sounds without implementing {@link SoundHolder} directly.
 */
public record SoundCue(
        @NotNull SoundRef sound,
        @NotNull AudioSource source,
        float volume,
        float pitch
) implements SoundHolder, Describable {

    public SoundCue {
        volume = Float.isFinite(volume) ? Math.max(0.0f, volume) : DEFAULT_VOLUME;
        pitch = Float.isFinite(pitch) ? Math.max(0.0f, pitch) : DEFAULT_PITCH;
    }

    public static @NotNull SoundCue of(@NotNull SoundRef sound, @NotNull AudioSource source, float volume, float pitch) {
        return new SoundCue(sound, source, volume, pitch);
    }

    public static @NotNull SoundCue ui(@NotNull SoundEvent event, float volume) {
        return new SoundCue(SoundRef.of(event), AudioSource.UI, volume, DEFAULT_PITCH);
    }

    public static @NotNull SoundCue ui(@NotNull Holder<SoundEvent> holder, float volume) {
        return new SoundCue(SoundRef.of(holder), AudioSource.UI, volume, DEFAULT_PITCH);
    }

    public static @NotNull SoundCue ui(@NotNull Identifier id, float volume, float pitch) {
        return new SoundCue(SoundRef.of(id), AudioSource.UI, volume, pitch);
    }

    public static @NotNull SoundCue silent() {
        return new SoundCue(SoundRef.silent(), DEFAULT_SOURCE, 0.0f, DEFAULT_PITCH);
    }

    @Override
    public SoundRef getSoundRef() {
        return sound;
    }

    @Override
    public AudioSource getAudioSource() {
        return source;
    }

    @Override
    public float getSoundVolume() {
        return volume;
    }

    @Override
    public float getSoundPitch() {
        return pitch;
    }

    @Override
    public String describe() {
        String idDesc = switch (sound) {
            case SoundRef.Silent ignored -> "<silent>";
            case SoundRef.Direct(Identifier id) -> id.toString();
            case SoundRef.ById(var rawId) -> String.valueOf(rawId.get());
        };
        return String.format(Locale.ROOT, "SoundCue[%s, source=%s, vol=%.2f, pitch=%.2f]", idDesc, source.name(), volume, pitch);
    }
}
