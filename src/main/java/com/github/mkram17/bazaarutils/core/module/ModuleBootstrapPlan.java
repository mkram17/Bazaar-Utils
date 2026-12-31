package com.github.mkram17.bazaarutils.core.module;

import org.jspecify.annotations.NullMarked;

import java.util.List;

/** Phase-staged module factory implemented by compile-time-generated {@code BazaarUtilsBootstrapPlan}. */
@NullMarked
@FunctionalInterface
public interface ModuleBootstrapPlan {
    List<ModuleEntry> createPhase(InitPhase phase);

    default BootstrapSummary summary() {
        return BootstrapSummary.EMPTY;
    }
}
