package com.github.mkram17.bazaarutils.core.compat;

import com.github.mkram17.bazaarutils.core.Describable;

import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jspecify.annotations.NullMarked;

/** Algebraic status of a registered {@link CompatEntry} for diagnostics and {@code /bu debug}. */
@NullMarked
public sealed interface CompatStatus extends Describable
        permits CompatStatus.Active,
                CompatStatus.ModAbsent,
                CompatStatus.VersionMismatch,
                CompatStatus.Failed {

    @Override
    default String describe() {
        return switch (this) {
            case Active active -> "Active(" + active.modId() + " " + active.detectedVersion().getFriendlyString() + ")";
            case ModAbsent absent -> "ModAbsent(" + absent.modId() + ")";
            case VersionMismatch mismatch -> "VersionMismatch(" + mismatch.modId() + " "
                    + mismatch.detectedVersion().getFriendlyString() + " !~ " + mismatch.expectedRange() + ")";
            case Failed failed -> "Failed(" + failed.modId() + ": " + failed.reason() + ")";
        };
    }

    record Active(String modId, Version detectedVersion) implements CompatStatus {}

    record ModAbsent(String modId) implements CompatStatus {}

    record VersionMismatch(
            String modId,
            Version detectedVersion,
            VersionPredicate expectedRange
    ) implements CompatStatus {}

    record Failed(String modId, String reason) implements CompatStatus {}
}
