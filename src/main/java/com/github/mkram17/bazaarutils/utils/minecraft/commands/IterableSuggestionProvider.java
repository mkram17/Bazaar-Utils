package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.mojang.brigadier.Message;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Dynamic {@link CommandSuggestionProvider} backed by a live {@link Iterable}, supporting
 * separate value, match-text, and tooltip mappers.
 */
public final class IterableSuggestionProvider<T> implements CommandSuggestionProvider {
    private final Supplier<? extends Iterable<T>> itemsSupplier;

    private final Function<T, String> valueMapper;
    private final @Nullable Function<T, String> matchTextMapper;
    private final @Nullable Function<T, @Nullable Message> tooltipMapper;

    private final boolean escapeValues;

    private IterableSuggestionProvider(
            @NotNull Supplier<? extends Iterable<T>> itemsSupplier,
            @NotNull Function<T, String> valueMapper,
            @Nullable Function<T, String> matchTextMapper,
            @Nullable Function<T, @Nullable Message> tooltipMapper,
            boolean escapeValues
    ) {
        this.itemsSupplier = itemsSupplier;
        this.valueMapper = valueMapper;
        this.matchTextMapper = matchTextMapper;
        this.tooltipMapper = tooltipMapper;
        this.escapeValues = escapeValues;
    }

    public static <T> @NotNull IterableSuggestionProvider<T> of(
            @NotNull Supplier<? extends Iterable<T>> itemsSupplier,
            @NotNull Function<T, String> valueMapper
    ) {
        return new IterableSuggestionProvider<>(itemsSupplier, valueMapper, null, null, false);
    }

    public static <T> @NotNull IterableSuggestionProvider<T> of(
            @NotNull Supplier<? extends Iterable<T>> itemsSupplier,
            @NotNull Function<T, String> valueMapper,
            @Nullable Function<T, @Nullable Message> tooltipMapper
    ) {
        return new IterableSuggestionProvider<>(itemsSupplier, valueMapper, null, tooltipMapper, false);
    }

    public static <T> @NotNull IterableSuggestionProvider<T> of(
            @NotNull Supplier<? extends Iterable<T>> itemsSupplier,
            @NotNull Function<T, String> valueMapper,
            @Nullable Function<T, String> matchTextMapper,
            @Nullable Function<T, @Nullable Message> tooltipMapper
    ) {
        return new IterableSuggestionProvider<>(itemsSupplier, valueMapper, matchTextMapper, tooltipMapper, false);
    }

    public @NotNull IterableSuggestionProvider<T> escaped() {
        return new IterableSuggestionProvider<>(itemsSupplier, valueMapper, matchTextMapper, tooltipMapper, true);
    }

    @Override
    public boolean shouldEscape() {
        return escapeValues;
    }

    @Override
    public CompletableFuture<Suggestions> getSuggestions(
            CommandContext<FabricClientCommandSource> context,
            SuggestionsBuilder builder
    ) {
        String remainingLower = normalizedRemaining(builder);

        for (T element : itemsSupplier.get()) {
            String value = valueMapper.apply(element);
            if (value == null) continue;

            boolean matched = matches(remainingLower, value);
            if (!matched && matchTextMapper != null) {
                String extraMatchText = matchTextMapper.apply(element);

                matched = extraMatchText != null && matches(remainingLower, extraMatchText);
            }
            if (!matched) continue;

            Message tooltip = tooltipMapper != null ? tooltipMapper.apply(element) : null;

            suggest(builder, value, tooltip);
        }

        return builder.buildFuture();
    }
}