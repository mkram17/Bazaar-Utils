package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Composes multiple {@link SuggestionProvider}s into a single merged suggestion response.
 */
public final class LayeredSuggestionProvider implements CommandSuggestionProvider {
    private final List<SuggestionProvider<FabricClientCommandSource>> providers;

    private LayeredSuggestionProvider(@NotNull List<SuggestionProvider<FabricClientCommandSource>> providers) {
        this.providers = List.copyOf(providers);
    }

    @SafeVarargs
    public static @NotNull LayeredSuggestionProvider of(
            @NotNull SuggestionProvider<FabricClientCommandSource>... providers
    ) {
        return new LayeredSuggestionProvider(List.of(providers));
    }

    @Override
    public CompletableFuture<Suggestions> getSuggestions(
            CommandContext<FabricClientCommandSource> context,
            SuggestionsBuilder builder
    ) throws CommandSyntaxException {
        if (providers.isEmpty()) return Suggestions.empty();
        if (providers.size() == 1) return providers.getFirst().getSuggestions(context, builder);

        List<CompletableFuture<Suggestions>> futures = new ArrayList<>(providers.size());
        for (SuggestionProvider<FabricClientCommandSource> provider : providers) {
            futures.add(provider.getSuggestions(context, builder.createOffset(builder.getStart())));
        }

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> {
                    List<Suggestions> results = new ArrayList<>(futures.size());
                    for (CompletableFuture<Suggestions> future : futures) {
                        results.add(future.join());
                    }
                    return Suggestions.merge(builder.getInput(), results);
                });
    }
}