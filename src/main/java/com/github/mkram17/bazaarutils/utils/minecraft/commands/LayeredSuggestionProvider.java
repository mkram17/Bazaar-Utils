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
        List<CompletableFuture<Suggestions>> futures = new ArrayList<>(providers.size());
        for (SuggestionProvider<FabricClientCommandSource> provider : providers) {
            futures.add(provider.getSuggestions(context, builder.createOffset(builder.getStart())));
        }

        return CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                .thenApply(ignored -> Suggestions.merge(
                        builder.getInput(),
                        futures.stream().map(CompletableFuture::join).toList()
                ));
    }
}