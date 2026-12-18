package com.github.mkram17.bazaarutils.commands.developer;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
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
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugEntry;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

public final class DevEntryArgument<E extends DebugEntry> implements ArgumentType<E> {
    private static final Collection<String> EXAMPLES = List.of("bazaarutils:profile/force_coop", "profile/force_coop");

    private static final DynamicCommandExceptionType UNKNOWN_ENTRY =
            new DynamicCommandExceptionType(id -> Component.literal("Unknown dev entry: " + id));

    private final Supplier<Map<Identifier, E>> entriesSupplier;

    private DevEntryArgument(Supplier<Map<Identifier, E>> entriesSupplier) {
        this.entriesSupplier = entriesSupplier;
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
            String ns = raw.substring(0, colon);
            String path = raw.substring(colon + 1);
            id = Identifier.tryBuild(ns, path);
        } else {
            id = Identifier.tryBuild(BazaarUtils.MOD_ID, raw);
        }

        if (id == null) {
            reader.setCursor(start);

            throw Identifier.ERROR_INVALID.createWithContext(reader);
        }

        E entry = entriesSupplier.get().get(id);
        if (entry == null) {
            reader.setCursor(start);
            throw UNKNOWN_ENTRY.createWithContext(reader, id);
        }

        return entry;
    }

    @Override
    public <S> CompletableFuture<Suggestions> listSuggestions(CommandContext<S> context, SuggestionsBuilder builder) {
        String remaining = builder.getRemaining().toLowerCase(Locale.ROOT);

        for (E entry : entriesSupplier.get().values()) {
            String full = entry.getLocation().toString();
            String path = entry.getLocation().getPath();

            if (SharedSuggestionProvider.matchesSubStr(remaining, full.toLowerCase(Locale.ROOT))
                    || SharedSuggestionProvider.matchesSubStr(remaining, path.toLowerCase(Locale.ROOT))) {
                String tooltip = formatEntryTooltip(entry);
                if (!tooltip.isEmpty()) {
                    builder.suggest(full, () -> tooltip);
                } else {
                    builder.suggest(full);
                }
            }
        }

        return builder.buildFuture();
    }

    private static String formatEntryTooltip(DebugEntry entry) {
        String statePrefix = switch (entry) {
            case DebugToggle toggle -> toggle.get() ? "[ON]" : "[OFF]";
            case DebugSelect<?> select -> "[current: " + (select.stateName() != null ? select.stateName() : "null") + "]";
            case DebugMultiSelect<?> multi -> {
                String serialized = multi.serialized();
                yield "[active: " + (serialized.isEmpty() ? "none" : serialized) + "]";
            }
            default -> "";
        };

        if (!entry.hasDescription()) return statePrefix;
        return statePrefix.isEmpty() ? entry.getDescription() : statePrefix + " " + entry.getDescription();
    }

    @Override
    public Collection<String> getExamples() {
        return EXAMPLES;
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
