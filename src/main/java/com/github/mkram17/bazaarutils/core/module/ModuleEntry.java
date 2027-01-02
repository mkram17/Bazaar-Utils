package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/** Immutable descriptor emitted by {@code BazaarUtilsBootstrapPlan} for a single module instance. */
@NullMarked
public record ModuleEntry(
        Object instance,
        @Nullable OnModuleInit initHook,
        boolean hasEventBusSubscriptions
) {}
