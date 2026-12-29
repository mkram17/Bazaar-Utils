package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.utils.codecs.annotations.IncludedCodec;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonElement;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.MapLike;
import com.mojang.serialization.RecordBuilder;
import com.mojang.serialization.codecs.KeyDispatchCodec;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;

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
    public static final @NotNull Codec<JsonElement> JSON_ELEMENT = new Codec<>() {
        @Override
        public <T> @NotNull DataResult<T> encode(@NotNull JsonElement input, @NotNull DynamicOps<T> ops, @NotNull T prefix) {
            return DataResult.success(JsonOps.INSTANCE.convertTo(ops, input));
        }

        @Override
        public <T> @NotNull DataResult<Pair<JsonElement, T>> decode(@NotNull DynamicOps<T> ops, @NotNull T input) {
            return DataResult.success(Pair.of(ops.convertTo(JsonOps.INSTANCE, input), ops.empty()));
        }
    };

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

    /**
     * Builds a {@link Codec} serializing {@link Enum} values by {@link Enum#name()} using a
     * pre-built {@link ImmutableMap} lookup (zero exception-driven control flow).
     */
    public static <E extends Enum<E>> @NotNull Codec<E> enumCodec(@NotNull Class<E> enumClass) {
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
    public static <E extends Enum<E> & StringRepresentable> @NotNull StringRepresentable.EnumCodec<E> stringRepresentableCodec(
            @NotNull Supplier<E[]> values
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
    public static <T> @NotNull Codec<T> catching(@NotNull Codec<T> delegate) {
        return new Codec<>() {
            @Override
            public <R> @NotNull DataResult<R> encode(@NotNull T input, @NotNull DynamicOps<R> ops, @NotNull R prefix) {
                return delegate.encode(input, ops, prefix);
            }

            @Override
            public <R> @NotNull DataResult<Pair<T, R>> decode(@NotNull DynamicOps<R> ops, @NotNull R input) {
                try {
                    return delegate.decode(ops, input);
                } catch (IllegalArgumentException exception) {
                    return DataResult.error(() -> errorMessage(exception));
                }
            }

            @Override
            public @NotNull String toString() {
                return delegate.toString();
            }
        };
    }

    /** Wraps {@code delegate} so {@link IllegalArgumentException} thrown on decode becomes {@link DataResult#error}. */
    public static <T> @NotNull MapCodec<T> catching(@NotNull MapCodec<T> delegate) {
        return new MapCodec<>() {
            @Override
            public <R> @NotNull DataResult<T> decode(@NotNull DynamicOps<R> ops, @NotNull MapLike<R> input) {
                try {
                    return delegate.decode(ops, input);
                } catch (IllegalArgumentException exception) {
                    return DataResult.error(() -> errorMessage(exception));
                }
            }

            @Override
            public <R> @NotNull RecordBuilder<R> encode(@NotNull T input, @NotNull DynamicOps<R> ops, @NotNull RecordBuilder<R> prefix) {
                return delegate.encode(input, ops, prefix);
            }

            @Override
            public <R> @NotNull Stream<R> keys(@NotNull DynamicOps<R> ops) {
                return delegate.keys(ops);
            }

            @Override
            public @NotNull String toString() {
                return delegate.toString();
            }
        };
    }

    /** Validates decoded/encoded values through {@code validator}, converting {@link IllegalArgumentException} into {@link DataResult#error}. */
    public static <T> @NotNull Codec<T> validated(@NotNull Codec<T> delegate, @NotNull Consumer<T> validator) {
        return delegate.validate(value -> {
            try {
                validator.accept(value);
                return DataResult.success(value);
            } catch (IllegalArgumentException exception) {
                return DataResult.error(() -> errorMessage(exception));
            }
        });
    }

    /** Builds a composable {@link MapCodec} dispatch backed by {@link KeyDispatchCodec}. */
    public static <K, V> @NotNull MapCodec<V> partialDispatchMap(
            @NotNull String typeKey,
            @NotNull Codec<K> keyCodec,
            @NotNull Function<? super V, ? extends DataResult<? extends K>> type,
            @NotNull Function<? super K, ? extends DataResult<? extends MapCodec<? extends V>>> codec
    ) {
        return new KeyDispatchCodec<>(keyCodec.fieldOf(typeKey), type, codec);
    }

    public static <T> @NotNull Codec<List<T>> mutableList(@NotNull Codec<T> elementCodec) {
        return Codec.list(elementCodec).xmap(ArrayList::new, Function.identity());
    }

    public static <T> @NotNull Codec<Set<T>> immutableSet(@NotNull Codec<T> elementCodec) {
        return elementCodec.listOf().xmap(Set::copyOf, List::copyOf);
    }

    private static @NotNull String errorMessage(@NotNull RuntimeException exception) {
        return Objects.requireNonNullElse(exception.getMessage(), exception.toString());
    }
}
