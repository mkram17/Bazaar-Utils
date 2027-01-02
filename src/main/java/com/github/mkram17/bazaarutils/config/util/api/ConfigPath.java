package com.github.mkram17.bazaarutils.config.util.api;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Optional;

/**
 * Immutable hierarchical path to a node in a {@link ConfigNode} tree (e.g.,
 * {@code buttons.bookmarks.open_bookmark}).
 */
@NullMarked
public record ConfigPath(ImmutableList<String> segments) {
    public static final ConfigPath ROOT = new ConfigPath(ImmutableList.of());

    private static final Splitter DOT_SPLITTER = Splitter.on('.').omitEmptyStrings();

    public static ConfigPath of(String... segments) {
        return segments.length == 0 ? ROOT : new ConfigPath(ImmutableList.copyOf(segments));
    }

    public static ConfigPath parse(String dotPath) {
        if (dotPath.isEmpty()) return ROOT;

        ImmutableList<String> parsed = ImmutableList.copyOf(DOT_SPLITTER.splitToList(dotPath));

        return parsed.isEmpty() ? ROOT : new ConfigPath(parsed);
    }

    public ConfigPath child(String segment) {
        return new ConfigPath(ImmutableList.<String>builderWithExpectedSize(segments.size() + 1)
                .addAll(segments)
                .add(segment)
                .build());
    }

    public Optional<ConfigPath> parent() {
        if (segments.isEmpty()) return Optional.empty();
        if (segments.size() == 1) return Optional.of(ROOT);

        return Optional.of(new ConfigPath(segments.subList(0, segments.size() - 1)));
    }

    public boolean isRoot() {
        return segments.isEmpty();
    }

    public @Nullable String leaf() {
        return segments.isEmpty() ? null : segments.getLast();
    }

    public String format() {
        return segments.isEmpty() ? "" : String.join(".", segments);
    }

    @Override
    public String toString() {
        return format();
    }
}
