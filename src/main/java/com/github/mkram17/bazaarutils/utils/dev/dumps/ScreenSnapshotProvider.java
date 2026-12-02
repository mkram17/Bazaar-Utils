package com.github.mkram17.bazaarutils.utils.dev.dumps;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A {@link DebugDumpProvider} that stores per-screen snapshots addressable by {@code screenId}. */
public interface ScreenSnapshotProvider extends DebugDumpProvider {
    @Nullable String inspectCommand(@NotNull String screenId);
}