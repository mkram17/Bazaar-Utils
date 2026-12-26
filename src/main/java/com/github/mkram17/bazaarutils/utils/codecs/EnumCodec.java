package com.github.mkram17.bazaarutils.utils.codecs;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import org.jetbrains.annotations.NotNull;

/**
 * Builds {@link Codec} instances serializing {@link Enum} values by {@link Enum#name()}.
 */
public final class EnumCodec {
    private EnumCodec() {}

    public static <E extends Enum<E>> @NotNull Codec<E> of(@NotNull Class<E> enumClass) {
        return Codec.STRING.comapFlatMap(
                raw -> {
                    try {
                        return DataResult.success(Enum.valueOf(enumClass, raw));
                    } catch (IllegalArgumentException e) {
                        return DataResult.error(() -> "Unknown " + enumClass.getSimpleName() + ": " + raw);
                    }
                },
                Enum::name
        );
    }
}
