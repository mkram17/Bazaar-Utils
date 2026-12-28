package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Immutable descriptor emitted by {@code BazaarUtilsBootstrapPlan} for a single module instance. */
public record ModuleEntry(
        @NotNull Object instance,
        @Nullable OnModuleInit initHook,
        boolean hasEventBusSubscriptions
) {}
