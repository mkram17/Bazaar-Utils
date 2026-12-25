package com.github.mkram17.bazaarutils.core.module;

import com.google.common.collect.ImmutableMap;
import org.jetbrains.annotations.NotNull;

/** Compile-time topology summary emitted on {@code BazaarUtilsBootstrapPlan}. */
public record BootstrapSummary(
        @NotNull ImmutableMap<InitPhase, Integer> bindingsByPhase,
        @NotNull ImmutableMap<String, Integer> stereotypeCounts,
        @NotNull ImmutableMap<Class<?>, Integer> injectedListCounts
) {
    public static final BootstrapSummary EMPTY =
            new BootstrapSummary(ImmutableMap.of(), ImmutableMap.of(), ImmutableMap.of());

    public int totalBindings() {
        int total = 0;
        for (int count : bindingsByPhase.values()) {
            total += count;
        }

        return total;
    }
}
