package com.github.mkram17.bazaarutils.events.bazaar.chat;

import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fluent regex dispatch table for Hypixel {@code [Bazaar] } chat messages.
 *
 * <p>Patterns match against the message body after {@value #BAZAAR_PREFIX}. Rules registered
 * with a leading token via {@link Builder#on(String, Pattern, Function)} are indexed in a
 * Guava {@link ImmutableListMultimap} for O(1) bucket lookup; tokenless rules fall back to
 * linear evaluation.
 */
public final class BazaarChatDispatch {
    static final String BAZAAR_PREFIX = "[Bazaar] ";

    private final ImmutableListMultimap<String, Entry> byFirstToken;
    private final ImmutableList<Entry> fallback;

    private BazaarChatDispatch(
            @NotNull ImmutableListMultimap<String, Entry> byFirstToken,
            @NotNull ImmutableList<Entry> fallback) {
        this.byFirstToken = byFirstToken;
        this.fallback = fallback;
    }

    static @NotNull Builder builder() {
        return new Builder();
    }

    /**
     * Parses a format-stripped chat message into the first matching {@link BazaarChatEvent},
     * or {@link Optional#empty()} if it is not a recognized {@code [Bazaar] } message.
     */
    @NotNull Optional<BazaarChatEvent> parse(@NotNull String strippedMessage, long receivedAt) {
        if (!strippedMessage.startsWith(BAZAAR_PREFIX)) {
            return Optional.empty();
        }

        String body = strippedMessage.substring(BAZAAR_PREFIX.length());
        String firstToken = extractFirstToken(body);

        if (!firstToken.isEmpty()) {
            for (Entry entry : byFirstToken.get(firstToken)) {
                Optional<BazaarChatEvent> matched = entry.tryMatch(body, strippedMessage, receivedAt);
                if (matched.isPresent()) return matched;
            }
        }

        for (Entry entry : fallback) {
            Optional<BazaarChatEvent> matched = entry.tryMatch(body, strippedMessage, receivedAt);
            if (matched.isPresent()) return matched;
        }

        return Optional.empty();
    }

    private static @NotNull String extractFirstToken(@NotNull String body) {
        int spaceIndex = body.indexOf(' ');
        return spaceIndex < 0 ? body : body.substring(0, spaceIndex);
    }

    /** Captures a successful regex match with typed group extractors backed by {@link LoreParser}. */
    public static final class ChatMatch {
        private final long receivedAt;
        private final @NotNull String message;
        private final @NotNull Matcher matcher;

        ChatMatch(long receivedAt, @NotNull String message, @NotNull Matcher matcher) {
            this.receivedAt = receivedAt;
            this.message = message;
            this.matcher = matcher;
        }

        public long receivedAt() {
            return receivedAt;
        }

        public @NotNull String message() {
            return message;
        }

        public @NotNull String text(@NotNull String group) {
            return matcher.group(group).trim();
        }

        public int integer(@NotNull String group) {
            return LoreParser.parseInt(matcher.group(group));
        }

        public double decimal(@NotNull String group) {
            return LoreParser.parseDouble(matcher.group(group));
        }

        public boolean flag(@NotNull String group) {
            return matcher.group(group) != null;
        }
    }

    @FunctionalInterface
    interface Registrar {
        void register(@NotNull Builder dispatch);
    }

    private record Entry(@NotNull Pattern pattern, @NotNull Function<ChatMatch, ? extends BazaarChatEvent> parser) {
        @NotNull Optional<BazaarChatEvent> tryMatch(
                @NotNull String body,
                @NotNull String rawMessage,
                long receivedAt) {
            Matcher matcher = pattern.matcher(body);
            if (!matcher.find()) return Optional.empty();
            return Optional.of(parser.apply(new ChatMatch(receivedAt, rawMessage, matcher)));
        }
    }

    public static final class Builder {
        private final ImmutableListMultimap.Builder<String, Entry> byFirstToken = ImmutableListMultimap.builder();
        private final ImmutableList.Builder<Entry> fallback = ImmutableList.builder();

        private Builder() {}

        @NotNull Builder include(@NotNull Registrar registrar) {
            registrar.register(this);
            return this;
        }

        public <E extends BazaarChatEvent> @NotNull Builder on(
                @NotNull String firstToken,
                @NotNull Pattern pattern,
                @NotNull Function<ChatMatch, E> parser) {
            byFirstToken.put(firstToken, new Entry(pattern, parser));
            return this;
        }

        public <E extends BazaarChatEvent> @NotNull Builder on(
                @NotNull Pattern pattern,
                @NotNull Function<ChatMatch, E> parser) {
            fallback.add(new Entry(pattern, parser));
            return this;
        }

        @NotNull BazaarChatDispatch build() {
            return new BazaarChatDispatch(byFirstToken.build(), fallback.build());
        }
    }
}
