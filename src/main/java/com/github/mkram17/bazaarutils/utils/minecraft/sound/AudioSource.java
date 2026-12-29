package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.NotNull;

/**
 * Config-facing mirror of vanilla {@link SoundSource}. Kept as its own enum rather than
 * exposing {@link SoundSource} directly in config, giving ResourcefulConfig a closed,
 * translatable set decoupled from vanilla reordering or renames.
 */
public enum AudioSource implements TranslatableEnum.WithHint {
    UI(SoundSource.UI),
    MASTER(SoundSource.MASTER),
    PLAYERS(SoundSource.PLAYERS),
    AMBIENT(SoundSource.AMBIENT),
    VOICE(SoundSource.VOICE),
    BLOCKS(SoundSource.BLOCKS),
    HOSTILE(SoundSource.HOSTILE),
    NEUTRAL(SoundSource.NEUTRAL),
    WEATHER(SoundSource.WEATHER),
    RECORDS(SoundSource.RECORDS),
    MUSIC(SoundSource.MUSIC);

    private final SoundSource vanilla;

    AudioSource(@NotNull SoundSource vanilla) {
        this.vanilla = vanilla;
    }

    public @NotNull SoundSource vanilla() {
        return vanilla;
    }

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.sound.source";
    }
}
