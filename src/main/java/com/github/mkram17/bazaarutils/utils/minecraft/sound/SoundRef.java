package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.function.Supplier;

public sealed interface SoundRef permits SoundRef.Direct, SoundRef.ById, SoundRef.Silent {
    Silent SILENT = new Silent();

    record Direct(Identifier id) implements SoundRef {
        public Direct {
            Objects.requireNonNull(id, "id");
        }
    }

    record ById(Supplier<String> rawId) implements SoundRef {
        public ById {
            Objects.requireNonNull(rawId, "rawId");
        }
    }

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
