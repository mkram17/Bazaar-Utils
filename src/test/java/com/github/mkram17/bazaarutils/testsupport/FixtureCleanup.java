package com.github.mkram17.bazaarutils.testsupport;

import org.jetbrains.annotations.Nullable;
import org.mockito.ScopedMock;

/** Shared safe teardown helper for test fixtures managing Mockito static/construction mocks. */
public final class FixtureCleanup {
    private FixtureCleanup() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static void closeSafely(@Nullable AutoCloseable @Nullable ... closeables) {
        if (closeables == null) return;

        Throwable primary = null;
        for (AutoCloseable closeable : closeables) {
            if (closeable == null) continue;
            if (closeable instanceof ScopedMock scopedMock && scopedMock.isClosed()) continue;

            try {
                closeable.close();
            } catch (Throwable failure) {
                if (primary == null) {
                    primary = failure;
                } else {
                    primary.addSuppressed(failure);
                }
            }
        }

        if (primary instanceof RuntimeException runtimeException) {
            throw runtimeException;
        }

        if (primary instanceof Error error) {
            throw error;
        }

        if (primary != null) {
            throw new IllegalStateException("Failed to close test fixture resource", primary);
        }
    }
}
