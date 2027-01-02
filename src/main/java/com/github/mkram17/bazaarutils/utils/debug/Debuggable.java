package com.github.mkram17.bazaarutils.utils.debug;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Self-rendering diagnostic trait for domain structures that can append their state directly
 * into a {@link DebugBuilder} without external formatter utility classes.
 */
@NullMarked
@FunctionalInterface
public interface Debuggable {
    void writeDebug(DebugBuilder out);

    /**
     * Diagnostic list-item trait carrying a header value, optional plain suffix,
     * optional clickable chat {@link DebugDocument.ActionLink}, and nested child fields.
     */
    interface Item extends Debuggable {
        Object debugHeader();

        default String debugHeaderSuffix() {
            return "";
        }

        default DebugDocument.@Nullable ActionLink debugAction() {
            return null;
        }
    }

    /**
     * Common contract for keyed screen snapshots supporting session history lookup,
     * tab-completion summaries, and {@link Debuggable} rendering.
     */
    interface ScreenSnapshot extends Debuggable {
        String screenId();

        String title();

        long capturedAtMs();

        /** Summary prefix (without relative age) shown in command suggestion tooltips. */
        String suggestionSummary();
    }
}
