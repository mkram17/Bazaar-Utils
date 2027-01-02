package com.github.mkram17.bazaarutils.core.api;

import com.github.mkram17.bazaarutils.core.Describable;

import org.jspecify.annotations.NullMarked;

/** Algebraic status of a discovered {@code "bazaarutils:v1"} extension for diagnostics and {@code /bu debug bazaarutils:system/general}. */
@NullMarked
public sealed interface ExtensionStatus extends Describable
        permits ExtensionStatus.Loaded,
                ExtensionStatus.Failed {

    String modId();

    @Override
    default String describe() {
        return switch (this) {
            case Loaded loaded -> "Loaded(" + loaded.className() + ")";
            case Failed failed -> "Failed(" + failed.stage() + ": " + failed.reason() + ")";
        };
    }

    record Loaded(String modId, String className) implements ExtensionStatus {}

    record Failed(String modId, String stage, String reason) implements ExtensionStatus {}
}
