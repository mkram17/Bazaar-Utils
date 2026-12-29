package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Open, {@link Identifier}-backed descriptor for structured error sources reported via
 * {@code PlayerChat.error(...)}.
 *
 * <p>Single-error callers construct {@link ErrorSource#of} / {@link ErrorSource#ofIds} inline;
 * multi-error owners share a single {@link Scope} (static or instance-scoped) to avoid repeating
 * path prefixes and default {@link DebugDumpTopic} IDs.
 */
public record ErrorSource(
        @NotNull Identifier id,
        @NotNull Set<Identifier> defaultTopics
) implements DiagnosticKey.Of<DiagnosticKey.Role.Error> {
    public ErrorSource {
        DiagnosticKey.validateNamespacedPath(id);
        defaultTopics = freezeTopics(defaultTopics);
    }

    // ── Factories ─────────────────────────────────────────────────────────────

    public static @NotNull ErrorSource of(@NotNull String path, @NotNull DebugDumpTopic... defaultTopics) {
        return of(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path), defaultTopics);
    }

    public static @NotNull ErrorSource of(@NotNull Identifier id, @NotNull DebugDumpTopic... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new ErrorSource(id, Set.of());
        }
        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        for (DebugDumpTopic topic : defaultTopics) {
            topicIds.add(topic.id());
        }
        return new ErrorSource(id, topicIds);
    }

    public static @NotNull ErrorSource ofIds(@NotNull String path, @NotNull Identifier... defaultTopics) {
        return ofIds(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path), defaultTopics);
    }

    public static @NotNull ErrorSource ofIds(@NotNull Identifier id, @NotNull Identifier... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new ErrorSource(id, Set.of());
        }
        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        Collections.addAll(topicIds, defaultTopics);
        return new ErrorSource(id, topicIds);
    }

    public static @NotNull Scope scope(@NotNull String prefix, @NotNull DebugDumpTopic... defaultTopics) {
        return scope(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, prefix), defaultTopics);
    }

    public static @NotNull Scope scope(@NotNull Identifier prefix, @NotNull DebugDumpTopic... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new Scope(prefix, Set.of());
        }
        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        for (DebugDumpTopic topic : defaultTopics) {
            topicIds.add(topic.id());
        }
        return new Scope(prefix, topicIds);
    }

    public static @NotNull Scope scopeIds(@NotNull String prefix, @NotNull Identifier... defaultTopics) {
        return scopeIds(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, prefix), defaultTopics);
    }

    public static @NotNull Scope scopeIds(@NotNull Identifier prefix, @NotNull Identifier... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new Scope(prefix, Set.of());
        }
        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        Collections.addAll(topicIds, defaultTopics);
        return new Scope(prefix, topicIds);
    }

    // ── Qualifiers ────────────────────────────────────────────────────────────

    public @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> with(@NotNull String... qualifiers) {
        return qualified(qualifiers);
    }

    public @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> with(@NotNull Describable qualifier) {
        return qualified(qualifier);
    }

    public @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> with(@NotNull Path qualifier) {
        return qualified(qualifier);
    }

    @Override
    public @NotNull String toString() {
        return throttleKey();
    }

    private static @NotNull Set<Identifier> freezeTopics(@NotNull Set<Identifier> topics) {
        if (topics.isEmpty()) {
            return Set.of();
        }
        Set<Identifier> validated = new LinkedHashSet<>(topics.size());
        for (Identifier topicId : topics) {
            validated.add(DiagnosticKey.validateNamespacedPath(topicId));
        }
        return Collections.unmodifiableSet(validated);
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Reusable prefix + default-topic factory for classes emitting multiple related errors. */
    public record Scope(
            @NotNull Identifier prefix,
            @NotNull Set<Identifier> defaultTopics
    ) {
        public Scope {
            DiagnosticKey.validatePath(prefix);
            defaultTopics = freezeTopics(defaultTopics);
        }

        public @NotNull ErrorSource of(@NotNull String leaf) {
            return new ErrorSource(childId(leaf), defaultTopics);
        }

        public @NotNull ErrorSource of(@NotNull String leaf, @NotNull DebugDumpTopic... extraTopics) {
            if (extraTopics.length == 0) {
                return of(leaf);
            }
            Set<Identifier> merged = new LinkedHashSet<>(defaultTopics);
            for (DebugDumpTopic topic : extraTopics) {
                merged.add(topic.id());
            }
            return new ErrorSource(childId(leaf), merged);
        }

        public @NotNull ErrorSource ofIds(@NotNull String leaf, @NotNull Identifier... extraTopics) {
            if (extraTopics.length == 0) {
                return of(leaf);
            }
            Set<Identifier> merged = new LinkedHashSet<>(defaultTopics);
            Collections.addAll(merged, extraTopics);
            return new ErrorSource(childId(leaf), merged);
        }

        private @NotNull Identifier childId(@NotNull String leaf) {
            return Identifier.fromNamespaceAndPath(prefix.getNamespace(), prefix.getPath() + "/" + leaf);
        }
    }
}
