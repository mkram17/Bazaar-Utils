package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.util.function.Supplier;

public sealed interface SoundRef permits SoundRef.Direct, SoundRef.ById, SoundRef.Silent {
    Silent SILENT = new Silent();

    record Direct(@NotNull Identifier id) implements SoundRef {}

    record ById(@NotNull Supplier<String> rawId) implements SoundRef {}

    record Silent() implements SoundRef {}

    static @NotNull SoundRef silent() {
        return SILENT;
    }

    static @NotNull SoundRef of(@NotNull Identifier id) {
        return new Direct(id);
    }

    static @NotNull SoundRef of(@NotNull SoundEvent event) {
        return new Direct(event.location());
    }

    static @NotNull SoundRef of(@NotNull Holder<SoundEvent> holder) {
        return new Direct(holder.value().location());
    }

    static @NotNull SoundRef of(@Nullable String rawId) {
        return rawId == null || rawId.isBlank() ? SILENT : new ById(() -> rawId);
    }

    static @NotNull SoundRef of(@NotNull Supplier<String> rawId) {
        return new ById(rawId);
    }
}
