package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.mojang.datafixers.util.Either;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.KeyDispatchCodec;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Shared DFU codec combinators and built-in {@link IncludedCodec} constants used by storage
 * definitions and generated {@code *Codec} companions.
 */
@NullMarked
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
    public static final Codec<JsonElement> JSON_ELEMENT = ExtraCodecs.JSON;

    @IncludedCodec
    public static final Codec<ZonedDateTime> ZONED_DATE_TIME =
            ExtraCodecs.temporalCodec(ISO_ZONED_FORMATTER).xmap(ZonedDateTime::from, Function.identity());

    @IncludedCodec
    public static final Codec<InclusiveRange<Integer>> INT_RANGE = InclusiveRange.INT;

    private CodecUtils() {}

    /**
     * Builds a {@link Codec} serializing {@link Enum} values by {@link Enum#name()} using a
     * pre-built {@link ImmutableMap} lookup (zero exception-driven control flow).
     */
    public static <E extends Enum<E>> Codec<E> enumCodec(Class<E> enumClass) {
        ImmutableMap.Builder<String, E> builder = ImmutableMap.builder();
        for (E constant : enumClass.getEnumConstants()) {
            builder.put(constant.name(), constant);
        }

        ImmutableMap<String, E> byName = builder.buildOrThrow();

        return Codec.STRING.comapFlatMap(
                raw -> {
                    E match = byName.get(raw);
                    return match != null
                            ? DataResult.success(match)
                            : DataResult.error(() -> "Unknown " + enumClass.getSimpleName() + ": " + raw);
                },
                Enum::name
        );
    }

    /**
     * Builds a {@link StringRepresentable.EnumCodec} encoding canonical {@link StringRepresentable#getSerializedName()}
     * values while decoding case-insensitively, failing fast if two constants collide after lowercasing.
     */
    public static <E extends Enum<E> & StringRepresentable> StringRepresentable.EnumCodec<E> stringRepresentableCodec(
            Supplier<E[]> values
    ) {
        E[] constants = values.get();
        ImmutableMap.Builder<String, E> builder = ImmutableMap.builderWithExpectedSize(constants.length);
        for (E constant : constants) {
            builder.put(constant.getSerializedName().toLowerCase(Locale.ROOT), constant);
        }

        ImmutableMap<String, E> byNormalizedName;
        try {
            byNormalizedName = builder.buildOrThrow();
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException(
                    "Duplicate normalized serialized name on "
                            + (constants.length > 0 ? constants[0].getDeclaringClass().getName() : "enum")
                            + ": " + exception.getMessage(),
                    exception);
        }

        return new StringRepresentable.EnumCodec<>(
                constants,
                raw -> raw == null ? null : byNormalizedName.get(raw.toLowerCase(Locale.ROOT))
        );
    }

    /** Wraps {@code delegate} so {@link IllegalArgumentException} thrown on decode becomes {@link DataResult#error}. */
    public static <T> Codec<T> catching(Codec<T> delegate) {
        return new Codec<>() {
            @Override
            public <R> DataResult<R> encode(T input, DynamicOps<R> ops, R prefix) {
                return delegate.encode(input, ops, prefix);
            }

            @Override
            public <R> DataResult<Pair<T, R>> decode(DynamicOps<R> ops, R input) {
                try {
                    return delegate.decode(ops, input);
                } catch (IllegalArgumentException exception) {
                    return DataResult.error(() -> errorMessage(exception));
                }
            }

            @Override
            public String toString() {
                return delegate.toString();
            }
        };
    }

    /** Wraps {@code delegate} so {@link IllegalArgumentException} thrown on decode becomes {@link DataResult#error}. */
    public static <T> MapCodec<T> catching(MapCodec<T> delegate) {
        return new MapCodec<>() {
            @Override
            public <R> DataResult<T> decode(DynamicOps<R> ops, MapLike<R> input) {
                try {
                    return delegate.decode(ops, input);
                } catch (IllegalArgumentException exception) {
                    return DataResult.error(() -> errorMessage(exception));
                }
            }

            @Override
            public <R> RecordBuilder<R> encode(T input, DynamicOps<R> ops, RecordBuilder<R> prefix) {
                return delegate.encode(input, ops, prefix);
            }

            @Override
            public <R> Stream<R> keys(DynamicOps<R> ops) {
                return delegate.keys(ops);
            }

            @Override
            public String toString() {
                return delegate.toString();
            }
        };
    }

    /** Validates decoded/encoded values through {@code validator}, converting {@link IllegalArgumentException} into {@link DataResult#error}. */
    public static <T> Codec<T> validated(Codec<T> delegate, Consumer<T> validator) {
        return delegate.validate(value -> {
            try {
                validator.accept(value);
                return DataResult.success(value);
            } catch (IllegalArgumentException exception) {
                return DataResult.error(() -> errorMessage(exception));
            }
        });
    }

    /**
     * Combines a compact shorthand codec with a full object codec, decoding either form and
     * encoding via {@code shorthandCodec} whenever {@code useShorthand} matches.
     */
    public static <T, S> Codec<T> withShorthand(
            Codec<S> shorthandCodec,
            Codec<T> fullCodec,
            Function<S, T> fromShorthand,
            Predicate<T> useShorthand,
            Function<T, S> toShorthand
    ) {
        return Codec.either(shorthandCodec, fullCodec).xmap(
                either -> either.map(fromShorthand, Function.identity()),
                value -> useShorthand.test(value)
                        ? Either.left(toShorthand.apply(value))
                        : Either.right(value)
        );
    }

    /** Builds a composable {@link MapCodec} dispatch backed by {@link KeyDispatchCodec}. */
    public static <K, V> MapCodec<V> partialDispatchMap(
            String typeKey,
            Codec<K> keyCodec,
            Function<? super V, ? extends DataResult<? extends K>> type,
            Function<? super K, ? extends DataResult<? extends MapCodec<? extends V>>> codec
    ) {
        return new KeyDispatchCodec<>(keyCodec.fieldOf(typeKey), type, codec);
    }

    public static <T> Codec<List<T>> mutableList(Codec<T> elementCodec) {
        return Codec.list(elementCodec).xmap(ArrayList::new, Function.identity());
    }

    public static <T> Codec<Set<T>> immutableSet(Codec<T> elementCodec) {
        return elementCodec.listOf().xmap(Set::copyOf, List::copyOf);
    }

    private static String errorMessage(RuntimeException exception) {
        return Objects.requireNonNullElse(exception.getMessage(), exception.toString());
    }
}
