package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.mojang.brigadier.Message;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.serialization.Codec;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.StringRepresentableArgument;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Reusable Brigadier argument backed by Minecraft's {@link StringRepresentableArgument},
 * with optional tooltip mapping for tab completions.
 */
@NullMarked
public final class EnumArgument<E extends Enum<E> & StringRepresentable> extends StringRepresentableArgument<E> {
    private final Supplier<E[]> valuesSupplier;
    private final @Nullable Function<E, @Nullable Message> tooltipMapper;

    private EnumArgument(
            Codec<E> codec,
            Supplier<E[]> valuesSupplier,
            @Nullable Function<E, @Nullable Message> tooltipMapper
    ) {
        super(codec, valuesSupplier);
        this.valuesSupplier = valuesSupplier;
        this.tooltipMapper = tooltipMapper;
    }

    public static <E extends Enum<E> & StringRepresentable> EnumArgument<E> of(
            Codec<E> codec,
            Supplier<E[]> valuesSupplier
    ) {
        return new EnumArgument<>(codec, valuesSupplier, null);
    }

    public static <E extends Enum<E> & StringRepresentable> EnumArgument<E> of(
            Codec<E> codec,
            Supplier<E[]> valuesSupplier,
            Function<E, @Nullable Message> tooltipMapper
    ) {
        return new EnumArgument<>(codec, valuesSupplier, tooltipMapper);
    }

    public static <E extends Enum<E> & StringRepresentable> E get(
            CommandContext<?> context,
            String name,
            Class<E> enumClass
    ) {
        return context.getArgument(name, enumClass);
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(
            CommandContext<S> context,
            SuggestionsBuilder builder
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
