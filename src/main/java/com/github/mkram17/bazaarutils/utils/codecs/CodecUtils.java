package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.utils.JsonUtils;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.util.InclusiveRange;
import org.jetbrains.annotations.NotNull;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Shared DFU codec combinators and built-in {@link IncludedCodec} constants used by storage
 * definitions and generated {@code *Codec} companions.
 */
public final class CodecUtils {
    private static final DateTimeFormatter ISO_ZONED_FORMATTER = DateTimeFormatter.ISO_ZONED_DATE_TIME;

    @IncludedCodec(keyable = true)
    public static final Codec<UUID> UUID = UUIDUtil.STRING_CODEC;

    @IncludedCodec(keyable = true)
    public static final Codec<Identifier> IDENTIFIER = Identifier.CODEC;

    @IncludedCodec(keyable = true)
    public static final Codec<Integer> INT_KEY = Codec.STRING.comapFlatMap(
            raw -> {
                try {
                    return DataResult.success(Integer.parseInt(raw));
                } catch (NumberFormatException exception) {
                    return DataResult.error(() -> "Invalid integer map key '" + raw + "'");
                }
            },
            Object::toString
    );

    @IncludedCodec(keyable = true)
    public static final Codec<Long> LONG_KEY = Codec.STRING.comapFlatMap(
            raw -> {
                try {
                    return DataResult.success(Long.parseLong(raw));
                } catch (NumberFormatException exception) {
                    return DataResult.error(() -> "Invalid long map key '" + raw + "'");
                }
            },
            Object::toString
    );

    @IncludedCodec
    public static final Codec<JsonElement> JSON_ELEMENT = JsonUtils.JSON_ELEMENT_CODEC;

    @IncludedCodec
    public static final Codec<ZonedDateTime> ZONED_DATE_TIME = Codec.STRING.comapFlatMap(
            raw -> {
                try {
                    return DataResult.success(ZonedDateTime.parse(raw, ISO_ZONED_FORMATTER));
                } catch (DateTimeParseException exception) {
                    return DataResult.error(() -> "Invalid ISO zoned date-time '" + raw + "': " + exception.getMessage());
                }
            },
            ISO_ZONED_FORMATTER::format
    );

    @IncludedCodec
    public static final Codec<InclusiveRange<Integer>> INT_RANGE = InclusiveRange.INT;

    private CodecUtils() {}

    /** Builds a {@link Codec} serializing {@link Enum} values by {@link Enum#name()}. */
    public static <E extends Enum<E>> @NotNull Codec<E> enumCodec(@NotNull Class<E> enumClass) {
        return Codec.STRING.comapFlatMap(
                raw -> {
                    try {
                        return DataResult.success(Enum.valueOf(enumClass, raw));
                    } catch (IllegalArgumentException exception) {
                        return DataResult.error(() -> "Unknown " + enumClass.getSimpleName() + ": " + raw);
                    }
                },
                Enum::name
        );
    }

    public static <T> @NotNull Codec<List<T>> mutableList(@NotNull Codec<T> elementCodec) {
        return Codec.list(elementCodec).xmap(ArrayList::new, Function.identity());
    }

    public static <T> @NotNull Codec<Set<T>> immutableSet(@NotNull Codec<T> elementCodec) {
        return elementCodec.listOf().xmap(Set::copyOf, List::copyOf);
    }
}
