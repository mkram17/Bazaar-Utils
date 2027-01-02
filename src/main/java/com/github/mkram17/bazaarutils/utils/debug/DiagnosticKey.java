package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;

import com.google.common.base.CharMatcher;
import com.google.common.base.Joiner;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FileUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
@NullMarked
public sealed interface DiagnosticKey extends Describable permits DiagnosticKey.Of {
    Of<Role.Dump> BUNDLE = dump("bundle");

    Identifier id();

    default List<String> qualifiers() {
        return List.of();
    }

    /** Default {@link DebugDumpTopic} IDs attached automatically when an {@link ErrorReport} renders this key. */
    default Set<Identifier> defaultTopics() {
        return Set.of();
    }

    /** Compares logical key identity ({@link #id()} and {@link #qualifiers()}) independent of wrapper type. */
    default boolean sameKeyAs(DiagnosticKey other) {
        return id().equals(other.id()) && qualifiers().equals(other.qualifiers());
    }

    /** Canonical, OS-portable filename stem (never strips mod prefixes; preserves foreign namespaces). */
    default String fileStem() {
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

        return ensurePortable(DiagnosticKeyFormat.DASH_JOINER.join(segments));
    }

    /** Stable logical key used for display labels and persisted summaries (preserves foreign namespaces). */
    default String throttleKey() {
        String base = id().getNamespace().equals(BazaarUtils.MOD_ID) ? id().getPath() : id().toString();

        List<String> parts = qualifiers();

        return parts.isEmpty()
                ? base
                : base + ":" + DiagnosticKeyFormat.COLON_JOINER.join(parts);
    }

    @Override
    default String describe() {
        return throttleKey();
    }

    DiagnosticKey qualified(String... parts);

    DiagnosticKey qualified(Describable qualifier);

    DiagnosticKey qualified(Path path);

    static Of<Role.Dump> dump(Identifier id) {
        return new SimpleDiagnosticKey<>(id);
    }

    static Of<Role.Dump> dump(String path) {
        return new SimpleDiagnosticKey<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path));
    }

    static Of<Role.Persisted> persisted(String stem) {
        return new SimpleDiagnosticKey<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, stem));
    }

    /** Validates non-empty paths without leading, trailing, or consecutive slashes (single-segment allowed). */
    static Identifier validatePath(Identifier id) {
        String path = id.getPath();

        if (path.isEmpty() || path.startsWith("/") || path.endsWith("/") || path.contains("//")) {
            throw new IllegalArgumentException("Invalid diagnostic key path: " + id);
        }

        return id;
    }

    /** Validates structured {@code <group>/<leaf>} paths (at least one slash, no empty segments). */
    static Identifier validateNamespacedPath(Identifier id) {
        validatePath(id);

        if (id.getPath().indexOf('/') <= 0) {
            throw new IllegalArgumentException("Diagnostic key path must contain '<group>/<leaf>': " + id);
        }

        return id;
    }

    static String sanitizeSegment(@Nullable String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }

        String collapsed = DiagnosticKeyFormat.UNSAFE_FILENAME_CHARS.collapseFrom(raw.toLowerCase(Locale.ROOT), '-');
        String trimmed = DiagnosticKeyFormat.DASH.trimFrom(collapsed);

        return trimmed.isEmpty() ? fallback : trimmed;
    }

    private static String ensurePortable(String segment) {
        return FileUtil.isPathPartPortable(segment) ? segment : segment + "_";
    }

    private static List<String> cleanQualifiers(String... parts) {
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
                    SimpleDiagnosticKey,
                    QualifiedDiagnosticKey {
        @Override
        default Of<R> qualified(String... parts) {
            List<String> cleaned = cleanQualifiers(parts);
            if (cleaned.isEmpty()) {
                return this;
            }

            if (this instanceof QualifiedDiagnosticKey<R, ?> existing) {
                return existing.append(cleaned);
            }

            return new QualifiedDiagnosticKey<>(this, cleaned);
        }

        @Override
        default Of<R> qualified(Describable qualifier) {
            return qualified(qualifier.describe());
        }

        @Override
        default Of<R> qualified(Path path) {
            return qualified(path.toString().replace('\\', '/'));
        }
    }
}

@NullMarked
final class DiagnosticKeyFormat {
    static final CharMatcher SAFE_FILENAME_CHARS = CharMatcher.inRange('a', 'z')
            .or(CharMatcher.inRange('0', '9'))
            .or(CharMatcher.anyOf("._-"));

    static final CharMatcher UNSAFE_FILENAME_CHARS = SAFE_FILENAME_CHARS.negate();

    static final CharMatcher DASH = CharMatcher.is('-');
    static final Joiner COLON_JOINER = Joiner.on(':');
    static final Joiner DASH_JOINER = Joiner.on('-');

    private DiagnosticKeyFormat() {}
}

@NullMarked
record SimpleDiagnosticKey<R extends DiagnosticKey.Role>(Identifier id) implements DiagnosticKey.Of<R> {
    SimpleDiagnosticKey {
        DiagnosticKey.validatePath(id);
    }

    @Override
    public String toString() {
        return throttleKey();
    }
}

@NullMarked
record QualifiedDiagnosticKey<R extends DiagnosticKey.Role, B extends DiagnosticKey.Of<R>>(
        B base,
        List<String> qualifiers
) implements DiagnosticKey.Of<R> {
    QualifiedDiagnosticKey {
        qualifiers = List.copyOf(qualifiers);

        if (qualifiers.isEmpty()) {
            throw new IllegalArgumentException("DiagnosticKey qualifiers must not be empty");
        }
    }

    QualifiedDiagnosticKey<R, B> append(List<String> extra) {
        if (extra.isEmpty()) {
            return this;
        }

        List<String> combined = new ArrayList<>(qualifiers.size() + extra.size());

        combined.addAll(qualifiers);
        combined.addAll(extra);

        return new QualifiedDiagnosticKey<>(base, combined);
    }

    @Override
    public Identifier id() {
        return base.id();
    }

    @Override
    public Set<Identifier> defaultTopics() {
        return base.defaultTopics();
    }

    @Override
    public String toString() {
        return throttleKey();
    }
}
