package com.github.mkram17.bazaarutils.core.api;

import org.jetbrains.annotations.NotNull;

/** Algebraic status of a discovered {@code "bazaarutils:v1"} extension for diagnostics and {@code /bu debug general}. */
public sealed interface ExtensionStatus
        permits ExtensionStatus.Loaded,
                ExtensionStatus.Failed {

    @NotNull String modId();

    record Loaded(@NotNull String modId, @NotNull String className) implements ExtensionStatus {}

    record Failed(@NotNull String modId, @NotNull String stage, @NotNull String reason) implements ExtensionStatus {}
}
