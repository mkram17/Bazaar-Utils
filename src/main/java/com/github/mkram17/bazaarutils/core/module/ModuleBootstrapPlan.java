package com.github.mkram17.bazaarutils.core.module;

import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Phase-staged module factory implemented by compile-time-generated {@code BazaarUtilsBootstrapPlan}. */
@FunctionalInterface
public interface ModuleBootstrapPlan {
    @NotNull List<ModuleEntry> createPhase(@NotNull InitPhase phase);

    default @NotNull BootstrapSummary summary() {
        return BootstrapSummary.EMPTY;
    }
}
