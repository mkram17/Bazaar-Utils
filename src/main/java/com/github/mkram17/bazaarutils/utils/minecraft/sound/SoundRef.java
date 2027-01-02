package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.function.Supplier;

@NullMarked
public sealed interface SoundRef permits SoundRef.Direct, SoundRef.ById, SoundRef.Silent {
    Silent SILENT = new Silent();

    record Direct(Identifier id) implements SoundRef {}

    record ById(Supplier<String> rawId) implements SoundRef {}

    record Silent() implements SoundRef {}

    static SoundRef silent() {
        return SILENT;
    }

    static SoundRef of(Identifier id) {
        return new Direct(id);
    }

    static SoundRef of(SoundEvent event) {
        return new Direct(event.location());
    }

    static SoundRef of(Holder<SoundEvent> holder) {
        return new Direct(holder.value().location());
    }

    static SoundRef of(@Nullable String rawId) {
        return rawId == null || rawId.isBlank() ? SILENT : new ById(() -> rawId);
    }

    static SoundRef of(Supplier<String> rawId) {
        return new ById(rawId);
    }
}
