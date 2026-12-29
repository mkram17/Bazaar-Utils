package com.github.mkram17.bazaarutils.utils.debug;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Self-rendering diagnostic trait for domain structures that can append their state directly
 * into a {@link DebugBuilder} without external formatter utility classes.
 */
@FunctionalInterface
public interface Debuggable {
    void writeDebug(@NotNull DebugBuilder out);

    /**
     * Diagnostic list-item trait carrying a header value, optional plain suffix,
     * optional clickable chat {@link DebugDocument.ActionLink}, and nested child fields.
     */
    interface Item extends Debuggable {
        @NotNull Object debugHeader();

        default @NotNull String debugHeaderSuffix() {
            return "";
        }

        default @Nullable DebugDocument.ActionLink debugAction() {
            return null;
        }
    }

    /**
     * Common contract for keyed screen snapshots supporting session history lookup,
     * tab-completion summaries, and {@link Debuggable} rendering.
     */
    interface ScreenSnapshot extends Debuggable {
        @NotNull String screenId();

        @NotNull String title();

        long capturedAtMs();

        /** Summary prefix (without relative age) shown in command suggestion tooltips. */
        @NotNull String suggestionSummary();
    }
}
