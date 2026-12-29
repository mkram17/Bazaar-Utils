package com.github.mkram17.bazaarutils.utils.minecraft.commands;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Reusable {@link Identifier}-backed Brigadier argument supporting shorthand namespace defaulting,
 * cursor rewind on invalid/unknown input, substring suggestions matching both full ID and path,
 * and optional tooltip mapping.
 */
public final class IdentifierArgument<T> implements ArgumentType<T> {
    private final @NotNull String defaultNamespace;
    private final @NotNull Function<Identifier, Optional<T>> resolver;
    private final @NotNull Supplier<? extends Iterable<T>> candidates;
    private final @NotNull Function<T, Identifier> idExtractor;
    private final @Nullable Function<T, @Nullable Message> tooltipMapper;
    private final @NotNull DynamicCommandExceptionType unknownException;
    private final @NotNull Collection<String> examples;

    private IdentifierArgument(
            @NotNull String defaultNamespace,
            @NotNull Function<Identifier, Optional<T>> resolver,
            @NotNull Supplier<? extends Iterable<T>> candidates,
            @NotNull Function<T, Identifier> idExtractor,
            @Nullable Function<T, @Nullable Message> tooltipMapper,
            @NotNull DynamicCommandExceptionType unknownException,
            @NotNull Collection<String> examples
    ) {
        this.defaultNamespace = defaultNamespace;
        this.resolver = resolver;
        this.candidates = candidates;
        this.idExtractor = idExtractor;
        this.tooltipMapper = tooltipMapper;
        this.unknownException = unknownException;
        this.examples = examples;
    }

    public static <T> @NotNull IdentifierArgument<T> of(
            @NotNull Function<Identifier, Optional<T>> resolver,
            @NotNull Supplier<? extends Iterable<T>> candidates,
            @NotNull Function<T, Identifier> idExtractor
    ) {
        return new IdentifierArgument<>(
                BazaarUtils.MOD_ID,
                resolver,
                candidates,
                idExtractor,
                null,
                new DynamicCommandExceptionType(id -> Component.literal("Unknown identifier: " + id)),
                List.of()
        );
    }

    public @NotNull IdentifierArgument<T> withDefaultNamespace(@NotNull String namespace) {
        return new IdentifierArgument<>(namespace, resolver, candidates, idExtractor, tooltipMapper, unknownException, examples);
    }

    public @NotNull IdentifierArgument<T> withTooltip(@NotNull Function<T, @Nullable Message> tooltipMapper) {
        return new IdentifierArgument<>(defaultNamespace, resolver, candidates, idExtractor, tooltipMapper, unknownException, examples);
    }

    public @NotNull IdentifierArgument<T> withUnknownMessage(@NotNull Function<Object, Component> messageFactory) {
        return new IdentifierArgument<>(
                defaultNamespace,
                resolver,
                candidates,
                idExtractor,
                tooltipMapper,
                new DynamicCommandExceptionType(messageFactory::apply),
                examples
        );
    }

    public @NotNull IdentifierArgument<T> withExamples(@NotNull Collection<String> examples) {
        return new IdentifierArgument<>(defaultNamespace, resolver, candidates, idExtractor, tooltipMapper, unknownException, List.copyOf(examples));
    }

    @Override
    public @NotNull T parse(@NotNull StringReader reader) throws CommandSyntaxException {
        int start = reader.getCursor();

        while (reader.canRead() && Identifier.isAllowedInIdentifier(reader.peek())) {
            reader.skip();
        }

        String raw = reader.getString().substring(start, reader.getCursor());
        if (raw.isEmpty()) {
            reader.setCursor(start);
            throw Identifier.ERROR_INVALID.createWithContext(reader);
        }

        Identifier id;
        int colon = raw.indexOf(':');
        if (colon >= 0) {
            id = Identifier.tryBuild(raw.substring(0, colon), raw.substring(colon + 1));
        } else {
            id = Identifier.tryBuild(defaultNamespace, raw);
        }

        if (id == null) {
            reader.setCursor(start);
            throw Identifier.ERROR_INVALID.createWithContext(reader);
        }

        Optional<T> resolved = resolver.apply(id);
        if (resolved.isEmpty()) {
            reader.setCursor(start);
            throw unknownException.createWithContext(reader, id);
        }

        return resolved.get();
    }

    @Override
    public <S> @NotNull CompletableFuture<Suggestions> listSuggestions(
            @NotNull CommandContext<S> context,
            @NotNull SuggestionsBuilder builder
    ) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);

        for (T candidate : candidates.get()) {
            Identifier id = idExtractor.apply(candidate);
            String full = id.toString();
            String path = id.getPath();

            if (SharedSuggestionProvider.matchesSubStr(remaining, full.toLowerCase(Locale.ROOT))
                    || SharedSuggestionProvider.matchesSubStr(remaining, path.toLowerCase(Locale.ROOT))) {
                Message tooltip = tooltipMapper != null ? tooltipMapper.apply(candidate) : null;
                if (tooltip != null) {
                    builder.suggest(full, tooltip);
                } else {
                    builder.suggest(full);
                }
            }
        }

        return builder.buildFuture();
    }

    @Override
    public @NotNull Collection<String> getExamples() {
        return examples;
    }
}
