package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Compile-time registry of {@code /bu debug} topics and {@link ErrorReport} attachments.
 * Declaration order defines the canonical order in {@code /bu debug} bundles.
 */
public enum DebugDumpTopic {
    GENERAL(null, "general", "General", true, false),
    API(null, "api", "API & Market Poller", true, false),
    PROFILE(null, "profile", "Profile", true, false),
    TAX(null, "tax", "Tax", true, false),
    SCREEN_HISTORY("screen", "history", "Screen: History", true, true),
    REQUESTS(null, "requests", "Request Buffer", true, false),
    RESOLUTION(null, "resolution", "Order Resolution & Synthesis", true, false),
    NOTIFICATIONS(null, "notifications", "Notifications", true, false),
    UPDATES(null, "updates", "Updates", true, false),
    SCREEN_ORDERS("screen", "orders", "Screen: Orders", false, false),
    SCREEN_SELLABLE("screen", "sellable", "Screen: Sellable", false, false);

    private final @Nullable String group;
    private final @NotNull String leaf;
    private final @NotNull String displayTitle;
    private final @NotNull String documentTitle;
    private final @NotNull String key;
    private final @NotNull String commandPath;
    private final boolean bundled;
    private final boolean groupDefault;

    DebugDumpTopic(
            @Nullable String group,
            @NotNull String leaf,
            @NotNull String displayTitle,
            boolean bundled,
            boolean groupDefault
    ) {
        this.group = group;
        this.leaf = leaf;
        this.displayTitle = displayTitle;
        this.documentTitle = "Bazaar Utils - " + displayTitle;
        this.key = group != null ? group + ":" + leaf : leaf;
        this.commandPath = group != null ? "/bu debug " + group + " " + leaf : "/bu debug " + leaf;
        this.bundled = bundled;
        this.groupDefault = groupDefault;
    }

    // ── Metadata ──────────────────────────────────────────────────────────────

    public @Nullable String group() {
        return group;
    }

    public @NotNull String leaf() {
        return leaf;
    }

    public @NotNull String displayTitle() {
        return displayTitle;
    }

    /** Default root header title for documents produced for this topic (e.g. {@code "Bazaar Utils - General"}). */
    public @NotNull String documentTitle() {
        return documentTitle;
    }

    /** Canonical colon-delimited key (e.g. {@code "general"} or {@code "screen:orders"}). */
    public @NotNull String key() {
        return key;
    }

    /** Full slash command path (e.g. {@code "/bu debug screen orders"}). */
    public @NotNull String commandPath() {
        return commandPath;
    }

    public boolean isGrouped() {
        return group != null;
    }

    public boolean isBundled() {
        return bundled;
    }

    public boolean isGroupDefault() {
        return groupDefault;
    }

    // ── Entry Factories ───────────────────────────────────────────────────────

    public @NotNull DebugDumpEntry live(@NotNull Consumer<DebugBuilder> writer) {
        return new DebugDumpEntry.Live(this, writer);
    }

    public @NotNull DebugDumpEntry live(@NotNull String title, @NotNull Consumer<DebugBuilder> writer) {
        return new DebugDumpEntry.Live(this, dump -> {
            dump.title(title);
            writer.accept(dump);
        });
    }

    public <S extends DebugScreenSnapshot> @NotNull DebugDumpEntry keyedScreen(
            @NotNull BoundedHistory.KeyedView<String, S> history,
            @NotNull Supplier<Optional<S>> activeSnapshot
    ) {
        return new DebugDumpEntry.KeyedScreen<>(this, history, activeSnapshot);
    }
}
