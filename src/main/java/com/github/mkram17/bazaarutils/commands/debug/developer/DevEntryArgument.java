package com.github.mkram17.bazaarutils.commands.debug.developer;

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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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

@NullMarked
public final class DevEntryArgument<E extends DebugEntry> implements ArgumentType<E> {
    private static final Collection<String> EXAMPLES = List.of("bazaarutils:profile/force_coop", "profile/force_coop");

    private final IdentifierArgument<E> delegate;

    private DevEntryArgument(Supplier<Map<Identifier, E>> entriesSupplier) {
        this.delegate = IdentifierArgument.<E>of(
                        id -> Optional.ofNullable(entriesSupplier.get().get(id)),
                        () -> entriesSupplier.get().values(),
                        DebugEntry::getLocation)
                .withTooltip(DevEntryArgument::tooltipFor)
                .withUnknownMessage(id -> Component.literal("Unknown dev entry: " + id))
                .withExamples(EXAMPLES);
    }

    public static DevEntryArgument<DebugToggle> toggles() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugToggles);
    }

    public static DevEntryArgument<DebugSelect<?>> selects() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugSelects);
    }

    public static DevEntryArgument<DebugMultiSelect<?>> multiSelects() {
        return new DevEntryArgument<>(DeveloperTools.INSTANCE::getDebugMultiSelects);
    }

    public static DebugToggle getToggle(CommandContext<?> context, String name) {
        return context.getArgument(name, DebugToggle.class);
    }

    public static DebugSelect<?> getSelect(CommandContext<?> context, String name) {
        return context.getArgument(name, DebugSelect.class);
    }

    public static DebugMultiSelect<?> getMultiSelect(CommandContext<?> context, String name) {
        return context.getArgument(name, DebugMultiSelect.class);
    }

    @Override
    public E parse(StringReader reader) throws CommandSyntaxException {
        return delegate.parse(reader);
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(
            CommandContext<S> context,
            SuggestionsBuilder builder
    ) {
        return delegate.listSuggestions(context, builder);
    }

    @Override
    public Collection<String> getExamples() {
        return delegate.getExamples();
    }

    private static @Nullable Message tooltipFor(DebugEntry entry) {
        String text = DeveloperTools.EntryState.inspect(entry)
                .map(DeveloperTools.EntryState::tooltip)
                .orElseGet(() -> entry.hasDescription() ? entry.getDescription() : "");
        return text.isEmpty() ? null : () -> text;
    }

    public static @Nullable String matchOption(List<String> options, String rawInput) {
        String trimmed = stripQuotes(rawInput.trim());

        for (String option : options) {
            if (option.equals(trimmed)) return option;
        }

        for (String option : options) {
            if (option.equalsIgnoreCase(trimmed)) return option;
        }

        return null;
    }

    public static String stripQuotes(String value) {
        if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
            return value.substring(1, value.length() - 1);
        }

        return value;
    }
}
