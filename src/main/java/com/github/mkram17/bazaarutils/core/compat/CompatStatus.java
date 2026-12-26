package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;

/** Algebraic status of a registered {@link CompatEntry} for diagnostics and {@code /bu debug}. */
public sealed interface CompatStatus
        permits CompatStatus.Active,
                CompatStatus.ModAbsent,
                CompatStatus.VersionMismatch,
                CompatStatus.Failed {

    record Active(@NotNull String modId, @NotNull Version detectedVersion) implements CompatStatus {}

    record ModAbsent(@NotNull String modId) implements CompatStatus {}

    record VersionMismatch(
            @NotNull String modId,
            @NotNull Version detectedVersion,
            @NotNull VersionPredicate expectedRange
    ) implements CompatStatus {}

    record Failed(@NotNull String modId, @NotNull String reason) implements CompatStatus {}
}
