package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;

import net.minecraft.resources.Identifier;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;

/**
 * Open, {@link Identifier}-backed descriptor for {@code /bu debug} topics and
 * {@link ErrorReport} attachments.
 *
 * <p>Modules declare their own {@code public static final DebugDumpTopic} constants and register
 * them via {@link DebugDump}; {@code DebugDumps} enforces uniqueness, reserved IDs, and
 * group-prefix collision safety at collection time.
 */
@NullMarked
public record DebugDumpTopic(
        Identifier id,
        String displayTitle,
        boolean bundled
) implements DiagnosticKey.Of<DiagnosticKey.Role.Dump> {
    public DebugDumpTopic {
        DiagnosticKey.validateNamespacedPath(id);
        if (displayTitle.isBlank()) {
            throw new IllegalArgumentException("DebugDumpTopic displayTitle must not be blank for " + id);
        }
    }

    // ── Factories ─────────────────────────────────────────────────────────────

    public static Identifier id(String path) {
        return DiagnosticKey.validateNamespacedPath(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, path));
    }

    public static DebugDumpTopic of(String path, String displayTitle) {
        return of(id(path), displayTitle, true);
    }

    public static DebugDumpTopic of(String path, String displayTitle, boolean bundled) {
        return of(id(path), displayTitle, bundled);
    }

    public static DebugDumpTopic of(Identifier id, String displayTitle) {
        return of(id, displayTitle, true);
    }

    public static DebugDumpTopic of(Identifier id, String displayTitle, boolean bundled) {
        return new DebugDumpTopic(id, displayTitle, bundled);
    }

    // ── Metadata ──────────────────────────────────────────────────────────────

    /** Canonical slash-delimited key (e.g. {@code "system/general"} or {@code "screen/orders"}). */
    public String key() {
        return id.getPath();
    }

    /** Final path segment (e.g. {@code "orders"} for {@code bazaarutils:screen/orders}). */
    public String leaf() {
        String path = id.getPath();
        int slash = path.lastIndexOf('/');

        return slash >= 0 ? path.substring(slash + 1) : path;
    }

    /** Default root header title for documents produced for this topic (e.g. {@code "Bazaar Utils - General"}). */
    public String documentTitle() {
        return "Bazaar Utils - " + displayTitle;
    }

    /** Full slash command path (e.g. {@code "/bu debug bazaarutils:screen/orders"}). */
    public String commandPath() {
        return "/bu debug " + id;
    }

    public boolean isBundled() {
        return bundled;
    }

    /** Every ancestor group prefix derived from {@link #id()} (e.g. {@code bazaarutils:a/b/c} → {@code [bazaarutils:a, bazaarutils:a/b]}). */
    public List<Identifier> groupPrefixes() {
        String path = id.getPath();
        List<Identifier> prefixes = new ArrayList<>();

        int slash = path.indexOf('/');
        while (slash > 0) {
            prefixes.add(Identifier.fromNamespaceAndPath(id.getNamespace(), path.substring(0, slash)));
            slash = path.indexOf('/', slash + 1);
        }

        return List.copyOf(prefixes);
    }

    @Override
    public String toString() {
        return throttleKey();
    }
}
