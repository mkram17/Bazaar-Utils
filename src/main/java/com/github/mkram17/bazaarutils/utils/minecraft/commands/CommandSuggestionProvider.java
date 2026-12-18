package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.mojang.brigadier.Message;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.commands.SharedSuggestionProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * Base Brigadier suggestion provider supporting substring matching, optional quoting,
 * and labeled {@link Message} tooltips.
 */
@FunctionalInterface
public interface CommandSuggestionProvider extends SuggestionProvider<FabricClientCommandSource> {
    default boolean shouldEscape() {
        return false;
    }

    default @NotNull String normalizedRemaining(@NotNull SuggestionsBuilder builder) {
        String remaining = builder.getRemaining();
        if (remaining.startsWith("\"")) {
            remaining = remaining.substring(1);
        }
        return remaining.toLowerCase(Locale.ROOT);
    }

    default boolean matches(@NotNull String remainingLower, @NotNull String candidate) {
        return remainingLower.isEmpty()
                || SharedSuggestionProvider.matchesSubStr(remainingLower, candidate.toLowerCase(Locale.ROOT));
    }

    default void suggest(
            @NotNull SuggestionsBuilder builder,
            @NotNull String value,
            @Nullable Message tooltip
    ) {
        String output = shouldEscape() ? StringArgumentType.escapeIfRequired(value) : value;
        if (tooltip != null) {
            builder.suggest(output, tooltip);
        } else {
            builder.suggest(output);
        }
    }
}