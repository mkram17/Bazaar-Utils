package com.github.mkram17.bazaarutils.core.module;

import com.google.common.collect.ImmutableList;
import org.jspecify.annotations.NullMarked;

/** Phase-staged module factory implemented by compile-time-generated {@code BazaarUtilsBootstrapPlan}. */
@NullMarked
@FunctionalInterface
public interface ModuleBootstrapPlan {
    ImmutableList<ModuleEntry> createPhase(InitPhase phase);

    default BootstrapSummary summary() {
        return BootstrapSummary.EMPTY;
    }
}
