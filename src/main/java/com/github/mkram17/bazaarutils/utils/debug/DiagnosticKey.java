package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.google.common.base.CharMatcher;
import com.google.common.base.Joiner;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FileUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Sealed, {@link Identifier}-backed diagnostic key monoid shared by {@link DebugDumpTopic},
 * {@link ErrorSource}, {@link CapturedDump}, and {@link ErrorReport}.
 *
 * <p>The root interface stays non-generic so mixed stores and commands ({@link CapturedDump},
 * {@code DebugCommands}) avoid wildcard sprawl, while {@link Of}{@code <R>} enforces domain
 * separation between {@link Role.Dump}, {@link Role.Error}, and {@link Role.Persisted} keys
 * at compile time.
 */
public sealed interface DiagnosticKey extends Describable permits DiagnosticKey.Of {
    @NotNull CharMatcher SAFE_FILENAME_CHARS = CharMatcher.inRange('a', 'z')
            .or(CharMatcher.inRange('0', '9'))
            .or(CharMatcher.anyOf("._-"));
    @NotNull CharMatcher UNSAFE_FILENAME_CHARS = SAFE_FILENAME_CHARS.negate();
    @NotNull CharMatcher DASH = CharMatcher.is('-');
    @NotNull Joiner COLON_JOINER = Joiner.on(':');
    @NotNull Joiner DASH_JOINER = Joiner.on('-');

    @NotNull Of<Role.Dump> BUNDLE = dump("bundle");

    @NotNull Identifier id();

    default @NotNull List<String> qualifiers() {
        return List.of();
    }

    /** Default {@link DebugDumpTopic} IDs attached automatically when an {@link ErrorReport} renders this key. */
    default @NotNull Set<Identifier> defaultTopics() {
        return Set.of();
    }

    /** Compares logical key identity ({@link #id()} and {@link #qualifiers()}) independent of wrapper type. */
    default boolean sameKeyAs(@NotNull DiagnosticKey other) {
        return id().equals(other.id()) && qualifiers().equals(other.qualifiers());
    }

    /** Canonical, OS-portable filename stem (never strips mod prefixes; preserves foreign namespaces). */
    default @NotNull String fileStem() {
        String rawBase = id().getNamespace().equals(BazaarUtils.MOD_ID)
                ? id().getPath().replace('/', '-')
                : id().getNamespace() + "-" + id().getPath().replace('/', '-');
        String base = sanitizeSegment(rawBase, "dump");
        List<String> parts = qualifiers();
        if (parts.isEmpty()) {
            return ensurePortable(base);
        }

        List<String> segments = new ArrayList<>(parts.size() + 1);
        segments.add(base);
        for (String part : parts) {
            String clean = sanitizeSegment(part, "");
            if (!clean.isEmpty()) {
                segments.add(clean);
            }
        }
        return ensurePortable(DASH_JOINER.join(segments));
    }

    /** Stable logical key used for display labels and persisted summaries (preserves foreign namespaces). */
    default @NotNull String throttleKey() {
        String base = id().getNamespace().equals(BazaarUtils.MOD_ID) ? id().getPath() : id().toString();
        List<String> parts = qualifiers();
        return parts.isEmpty()
                ? base
                : base + ":" + COLON_JOINER.join(parts);
    }

    @Override
    default @NotNull String describe() {
        return throttleKey();
    }

    @NotNull DiagnosticKey qualified(@NotNull String... parts);

    @NotNull DiagnosticKey qualified(@NotNull Describable qualifier);

    @NotNull DiagnosticKey qualified(@NotNull Path path);

    static @NotNull Of<Role.Dump> dump(@NotNull Identifier id) {
        return new Simple<>(id);
    }

    static @NotNull Of<Role.Dump> dump(@NotNull String path) {
        return new Simple<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path));
    }

    static @NotNull Of<Role.Persisted> persisted(@NotNull String stem) {
        return new Simple<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, stem));
    }

    /** Validates non-empty paths without leading, trailing, or consecutive slashes (single-segment allowed). */
    static @NotNull Identifier validatePath(@NotNull Identifier id) {
        String path = id.getPath();
        if (path.isEmpty() || path.startsWith("/") || path.endsWith("/") || path.contains("//")) {
            throw new IllegalArgumentException("Invalid diagnostic key path: " + id);
        }
        return id;
    }

    /** Validates structured {@code <group>/<leaf>} paths (at least one slash, no empty segments). */
    static @NotNull Identifier validateNamespacedPath(@NotNull Identifier id) {
        validatePath(id);
        if (id.getPath().indexOf('/') <= 0) {
            throw new IllegalArgumentException("Diagnostic key path must contain '<group>/<leaf>': " + id);
        }
        return id;
    }

    static @NotNull String sanitizeSegment(@Nullable String raw, @NotNull String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String collapsed = UNSAFE_FILENAME_CHARS.collapseFrom(raw.toLowerCase(Locale.ROOT), '-');
        String trimmed = DASH.trimFrom(collapsed);
        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static @NotNull String ensurePortable(@NotNull String segment) {
        return FileUtil.isPathPartPortable(segment) ? segment : segment + "_";
    }

    private static @NotNull List<String> cleanQualifiers(@NotNull String... parts) {
        List<String> cleaned = new ArrayList<>(parts.length);
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                cleaned.add(trimmed);
            }
        }
        return cleaned;
    }

    // ── Phantom Roles & Role-Typed Key ────────────────────────────────────────

    sealed interface Role permits Role.Dump, Role.Error, Role.Persisted {
        enum Dump implements Role {}

        enum Error implements Role {}

        enum Persisted implements Role {}
    }

    sealed interface Of<R extends Role> extends DiagnosticKey
            permits DebugDumpTopic,
                    ErrorSource,
                    Simple,
                    Qualified {
        @Override
        default @NotNull Of<R> qualified(@NotNull String... parts) {
            List<String> cleaned = cleanQualifiers(parts);
            if (cleaned.isEmpty()) {
                return this;
            }

            if (this instanceof Qualified<R, ?> existing) {
                return existing.append(cleaned);
            }
            return new Qualified<>(this, cleaned);
        }

        @Override
        default @NotNull Of<R> qualified(@NotNull Describable qualifier) {
            return qualified(qualifier.describe());
        }

        @Override
        default @NotNull Of<R> qualified(@NotNull Path path) {
            return qualified(path.toString().replace('\\', '/'));
        }
    }

    // ── Value Implementations ─────────────────────────────────────────────────

    record Simple<R extends Role>(@NotNull Identifier id) implements Of<R> {
        public Simple {
            validatePath(id);
        }

        @Override
        public @NotNull String toString() {
            return throttleKey();
        }
    }

    record Qualified<R extends Role, B extends Of<R>>(
            @NotNull B base,
            @NotNull List<String> qualifiers
    ) implements Of<R> {
        public Qualified {
            qualifiers = List.copyOf(qualifiers);
            if (qualifiers.isEmpty()) {
                throw new IllegalArgumentException("DiagnosticKey qualifiers must not be empty");
            }
        }

        @NotNull Qualified<R, B> append(@NotNull List<String> extra) {
            if (extra.isEmpty()) {
                return this;
            }
            List<String> combined = new ArrayList<>(qualifiers.size() + extra.size());
            combined.addAll(qualifiers);
            combined.addAll(extra);
            return new Qualified<>(base, combined);
        }

        @Override
        public @NotNull Identifier id() {
            return base.id();
        }

        @Override
        public @NotNull Set<Identifier> defaultTopics() {
            return base.defaultTopics();
        }

        @Override
        public @NotNull String toString() {
            return throttleKey();
        }
    }
}
