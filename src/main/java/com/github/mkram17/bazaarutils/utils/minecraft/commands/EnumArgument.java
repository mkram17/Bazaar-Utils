package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.mojang.brigadier.Message;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.serialization.Codec;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Reusable Brigadier argument backed by Minecraft's {@link StringRepresentableArgument},
 * with optional tooltip mapping for tab completions.
 */
public final class EnumArgument<E extends Enum<E> & StringRepresentable> extends StringRepresentableArgument<E> {
    private final @NotNull Supplier<E[]> valuesSupplier;
    private final @Nullable Function<E, @Nullable Message> tooltipMapper;

    private EnumArgument(
            @NotNull Codec<E> codec,
            @NotNull Supplier<E[]> valuesSupplier,
            @Nullable Function<E, @Nullable Message> tooltipMapper
    ) {
        super(codec, valuesSupplier);
        this.valuesSupplier = valuesSupplier;
        this.tooltipMapper = tooltipMapper;
    }

    public static <E extends Enum<E> & StringRepresentable> @NotNull EnumArgument<E> of(
            @NotNull Codec<E> codec,
            @NotNull Supplier<E[]> valuesSupplier
    ) {
        return new EnumArgument<>(codec, valuesSupplier, null);
    }

    public static <E extends Enum<E> & StringRepresentable> @NotNull EnumArgument<E> of(
            @NotNull Codec<E> codec,
            @NotNull Supplier<E[]> valuesSupplier,
            @NotNull Function<E, @Nullable Message> tooltipMapper
    ) {
        return new EnumArgument<>(codec, valuesSupplier, tooltipMapper);
    }

    public static <E extends Enum<E> & StringRepresentable> @NotNull E get(
            @NotNull CommandContext<?> context,
            @NotNull String name,
            @NotNull Class<E> enumClass
    ) {
        return context.getArgument(name, enumClass);
    }

    @Override
    public <S> @NotNull CompletableFuture<Suggestions> listSuggestions(
            @NotNull CommandContext<S> context,
            @NotNull SuggestionsBuilder builder
    ) {
        if (tooltipMapper == null) {
            return super.listSuggestions(context, builder);
        }

        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);
        for (E constant : valuesSupplier.get()) {
            String serialized = constant.getSerializedName();
            if (SharedSuggestionProvider.matchesSubStr(remaining, serialized.toLowerCase(Locale.ROOT))) {
                Message tooltip = tooltipMapper.apply(constant);
                if (tooltip != null) {
                    builder.suggest(serialized, tooltip);
                } else {
                    builder.suggest(serialized);
                }
            }
        }
        return builder.buildFuture();
    }
}
