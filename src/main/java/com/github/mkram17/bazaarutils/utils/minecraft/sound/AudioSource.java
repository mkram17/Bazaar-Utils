package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.teamresourceful.resourcefulconfig.api.types.info.TooltipProvider;
import com.teamresourceful.resourcefulconfig.api.types.info.Translatable;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Config-facing mirror of vanilla {@link SoundSource}. Kept as its own enum rather than
 * exposing {@link SoundSource} directly in config, giving ResourcefulConfig a closed,
 * translatable set decoupled from vanilla reordering or renames.
 */
public enum AudioSource implements Translatable, TooltipProvider {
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
    public String getTranslationKey() {
        return "bazaarutils.config.audio_source." + name().toLowerCase(Locale.ROOT) + ".label";
    }

    @Override
    public MutableComponent getTooltip() {
        return Component.translatable("bazaarutils.config.audio_source." + name().toLowerCase(Locale.ROOT) + ".hint");
    }
}
