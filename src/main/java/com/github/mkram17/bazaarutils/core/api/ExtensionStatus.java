package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.core.Describable;
import org.jetbrains.annotations.NotNull;

/** Algebraic status of a discovered {@code "bazaarutils:v1"} extension for diagnostics and {@code /bu debug bazaarutils:system/general}. */
public sealed interface ExtensionStatus extends Describable
        permits ExtensionStatus.Loaded,
                ExtensionStatus.Failed {

    @NotNull String modId();

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Loaded loaded -> "Loaded(" + loaded.className() + ")";
            case Failed failed -> "Failed(" + failed.stage() + ": " + failed.reason() + ")";
        };
    }

    record Loaded(@NotNull String modId, @NotNull String className) implements ExtensionStatus {}

    record Failed(@NotNull String modId, @NotNull String stage, @NotNull String reason) implements ExtensionStatus {}
}
