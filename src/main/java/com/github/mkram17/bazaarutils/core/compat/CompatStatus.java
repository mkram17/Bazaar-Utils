package com.github.mkram17.bazaarutils.core.compat;

import com.github.mkram17.bazaarutils.core.Describable;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;

/** Algebraic status of a registered {@link CompatEntry} for diagnostics and {@code /bu debug}. */
public sealed interface CompatStatus extends Describable
        permits CompatStatus.Active,
                CompatStatus.ModAbsent,
                CompatStatus.VersionMismatch,
                CompatStatus.Failed {

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Active active -> "Active(" + active.modId() + " " + active.detectedVersion().getFriendlyString() + ")";
            case ModAbsent absent -> "ModAbsent(" + absent.modId() + ")";
            case VersionMismatch mismatch -> "VersionMismatch(" + mismatch.modId() + " "
                    + mismatch.detectedVersion().getFriendlyString() + " !~ " + mismatch.expectedRange() + ")";
            case Failed failed -> "Failed(" + failed.modId() + ": " + failed.reason() + ")";
        };
    }

    record Active(@NotNull String modId, @NotNull Version detectedVersion) implements CompatStatus {}

    record ModAbsent(@NotNull String modId) implements CompatStatus {}

    record VersionMismatch(
            @NotNull String modId,
            @NotNull Version detectedVersion,
            @NotNull VersionPredicate expectedRange
    ) implements CompatStatus {}

    record Failed(@NotNull String modId, @NotNull String reason) implements CompatStatus {}
}
