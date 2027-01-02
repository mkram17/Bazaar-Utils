package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;

import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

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
@NullMarked
public record ErrorSource(
        Identifier id,
        Set<Identifier> defaultTopics
) implements DiagnosticKey.Of<DiagnosticKey.Role.Error> {
    public ErrorSource {
        DiagnosticKey.validateNamespacedPath(id);
        defaultTopics = freezeTopics(defaultTopics);
    }

    // ── Factories ─────────────────────────────────────────────────────────────

    public static ErrorSource of(String path, DebugDumpTopic... defaultTopics) {
        return of(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path), defaultTopics);
    }

    public static ErrorSource of(Identifier id, DebugDumpTopic... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new ErrorSource(id, Set.of());
        }

        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        for (DebugDumpTopic topic : defaultTopics) {
            topicIds.add(topic.id());
        }

        return new ErrorSource(id, topicIds);
    }

    public static ErrorSource ofIds(String path, Identifier... defaultTopics) {
        return ofIds(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path), defaultTopics);
    }

    public static ErrorSource ofIds(Identifier id, Identifier... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new ErrorSource(id, Set.of());
        }

        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        Collections.addAll(topicIds, defaultTopics);

        return new ErrorSource(id, topicIds);
    }

    public static Scope scope(String prefix, DebugDumpTopic... defaultTopics) {
        return scope(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, prefix), defaultTopics);
    }

    public static Scope scope(Identifier prefix, DebugDumpTopic... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new Scope(prefix, Set.of());
        }

        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        for (DebugDumpTopic topic : defaultTopics) {
            topicIds.add(topic.id());
        }

        return new Scope(prefix, topicIds);
    }

    public static Scope scopeIds(String prefix, Identifier... defaultTopics) {
        return scopeIds(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, prefix), defaultTopics);
    }

    public static Scope scopeIds(Identifier prefix, Identifier... defaultTopics) {
        if (defaultTopics.length == 0) {
            return new Scope(prefix, Set.of());
        }

        Set<Identifier> topicIds = new LinkedHashSet<>(defaultTopics.length);
        Collections.addAll(topicIds, defaultTopics);

        return new Scope(prefix, topicIds);
    }

    // ── Qualifiers ────────────────────────────────────────────────────────────

    public DiagnosticKey.Of<DiagnosticKey.Role.Error> with(String... qualifiers) {
        return qualified(qualifiers);
    }

    public DiagnosticKey.Of<DiagnosticKey.Role.Error> with(Describable qualifier) {
        return qualified(qualifier);
    }

    public DiagnosticKey.Of<DiagnosticKey.Role.Error> with(Path qualifier) {
        return qualified(qualifier);
    }

    @Override
    public String toString() {
        return throttleKey();
    }

    private static Set<Identifier> freezeTopics(Set<Identifier> topics) {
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
            Identifier prefix,
            Set<Identifier> defaultTopics
    ) {
        public Scope {
            DiagnosticKey.validatePath(prefix);
            defaultTopics = freezeTopics(defaultTopics);
        }

        public ErrorSource of(String leaf) {
            return new ErrorSource(childId(leaf), defaultTopics);
        }

        public ErrorSource of(String leaf, DebugDumpTopic... extraTopics) {
            if (extraTopics.length == 0) {
                return of(leaf);
            }

            Set<Identifier> merged = new LinkedHashSet<>(defaultTopics);
            for (DebugDumpTopic topic : extraTopics) {
                merged.add(topic.id());
            }

            return new ErrorSource(childId(leaf), merged);
        }

        public ErrorSource ofIds(String leaf, Identifier... extraTopics) {
            if (extraTopics.length == 0) {
                return of(leaf);
            }

            Set<Identifier> merged = new LinkedHashSet<>(defaultTopics);
            Collections.addAll(merged, extraTopics);

            return new ErrorSource(childId(leaf), merged);
        }

        private Identifier childId(String leaf) {
            return Identifier.fromNamespaceAndPath(prefix.getNamespace(), prefix.getPath() + "/" + leaf);
        }
    }
}
