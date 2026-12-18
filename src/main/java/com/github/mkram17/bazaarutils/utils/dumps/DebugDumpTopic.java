package com.github.mkram17.bazaarutils.utils.dumps;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Compile-time registry of {@code /bu debug} topics and {@link ErrorReport} attachments.
 */
public enum DebugDumpTopic {
    GENERAL("general"),
    API("api"),
    PROFILE("profile"),
    TAX("tax"),
    REQUESTS("requests"),
    RESOLUTION("resolution"),
    SCREEN_HISTORY("screen", "history"),
    SCREEN_ORDERS("screen", "orders"),
    SCREEN_SELLABLE("screen", "sellable"),
    NOTIFICATIONS("notifications");

    private final @Nullable String group;
    private final @NotNull String leaf;
    private final @NotNull String key;
    private final @NotNull String commandPath;

    DebugDumpTopic(@NotNull String leaf) {
        this(null, leaf);
    }

    DebugDumpTopic(@Nullable String group, @NotNull String leaf) {
        this.group = group;
        this.leaf = leaf;
        this.key = group != null ? group + ":" + leaf : leaf;
        this.commandPath = group != null ? "/bu debug " + group + " " + leaf : "/bu debug " + leaf;
    }

    public @Nullable String group() {
        return group;
    }

    public @NotNull String leaf() {
        return leaf;
    }

    public boolean isGrouped() {
        return group != null;
    }

    /** Canonical colon-delimited key (e.g. {@code "general"} or {@code "screen:orders"}). */
    public @NotNull String key() {
        return key;
    }

    /** Full slash command path (e.g. {@code "/bu debug screen orders"}). */
    public @NotNull String commandPath() {
        return commandPath;
    }
}