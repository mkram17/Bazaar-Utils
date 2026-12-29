package com.github.mkram17.bazaarutils.commands.developer;

import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IdentifierArgument;
import com.mojang.brigadier.Message;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugEntry;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class DevEntryArgument<E extends DebugEntry> implements ArgumentType<E> {
    private static final @NotNull Collection<String> EXAMPLES = List.of("bazaarutils:profile/force_coop", "profile/force_coop");

    private final @NotNull IdentifierArgument<E> delegate;

    private DevEntryArgument(@NotNull Supplier<Map<Identifier, E>> entriesSupplier) {
        this.delegate = IdentifierArgument.<E>of(
                        id -> Optional.ofNullable(entriesSupplier.get().get(id)),
                        () -> entriesSupplier.get().values(),
                        DebugEntry::getLocation)
                .withTooltip(DevEntryArgument::tooltipFor)
                .withUnknownMessage(id -> Component.literal("Unknown dev entry: " + id))
                .withExamples(EXAMPLES);
    }

    public static @NotNull DevEntryArgument<DebugToggle> toggles() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugToggles);
    }

    public static @NotNull DevEntryArgument<DebugSelect<?>> selects() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugSelects);
    }

    public static @NotNull DevEntryArgument<DebugMultiSelect<?>> multiSelects() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugMultiSelects);
    }

    public static @NotNull DebugToggle getToggle(@NotNull CommandContext<?> context, @NotNull String name) {
        return context.getArgument(name, DebugToggle.class);
    }

    public static @NotNull DebugSelect<?> getSelect(@NotNull CommandContext<?> context, @NotNull String name) {
        return context.getArgument(name, DebugSelect.class);
    }

    public static @NotNull DebugMultiSelect<?> getMultiSelect(@NotNull CommandContext<?> context, @NotNull String name) {
        return context.getArgument(name, DebugMultiSelect.class);
    }

    @Override
    public @NotNull E parse(@NotNull StringReader reader) throws CommandSyntaxException {
        return delegate.parse(reader);
    }

    @Override
    public <S> @NotNull CompletableFuture<Suggestions> listSuggestions(
            @NotNull CommandContext<S> context,
            @NotNull SuggestionsBuilder builder
    ) {
        return delegate.listSuggestions(context, builder);
    }

    @Override
    public @NotNull Collection<String> getExamples() {
        return delegate.getExamples();
    }

    private static @Nullable Message tooltipFor(@NotNull DebugEntry entry) {
        String text = DeveloperTools.EntryState.inspect(entry)
                .map(DeveloperTools.EntryState::tooltip)
                .orElseGet(() -> entry.hasDescription() ? entry.getDescription() : "");
        return text.isEmpty() ? null : () -> text;
    }

    public static @Nullable String matchOption(@NotNull List<String> options, @NotNull String rawInput) {
        String trimmed = stripQuotes(rawInput.trim());

        for (String option : options) {
            if (option.equals(trimmed)) return option;
        }

        for (String option : options) {
            if (option.equalsIgnoreCase(trimmed)) return option;
        }

        return null;
    }

    public static @NotNull String stripQuotes(@NotNull String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }

        return value;
    }
}
