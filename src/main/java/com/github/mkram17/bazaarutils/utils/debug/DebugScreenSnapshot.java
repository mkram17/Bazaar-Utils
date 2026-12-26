package com.github.mkram17.bazaarutils.utils.debug;

import org.jetbrains.annotations.NotNull;

/**
 * Common contract for keyed screen snapshots supporting session history lookup,
 * tab-completion summaries, and {@link DebugBuilder} rendering.
 */
public interface DebugScreenSnapshot {
    @NotNull String screenId();

    @NotNull String title();

    long capturedAtMs();

    /** Summary prefix (without relative age) shown in command suggestion tooltips. */
    @NotNull String suggestionSummary();

    /** Appends this snapshot's diagnostic fields and lists to {@code dump}. */
    void appendTo(@NotNull DebugBuilder dump);
}
