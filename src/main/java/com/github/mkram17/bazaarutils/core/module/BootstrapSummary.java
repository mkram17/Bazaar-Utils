package com.github.mkram17.bazaarutils.core.module;

import com.google.common.collect.ImmutableMap;
import org.jspecify.annotations.NullMarked;

/** Compile-time topology summary emitted on {@code BazaarUtilsBootstrapPlan}. */
@NullMarked
public record BootstrapSummary(
        ImmutableMap<InitPhase, Integer> bindingsByPhase,
        ImmutableMap<String, Integer> stereotypeCounts,
        ImmutableMap<Class<?>, Integer> injectedCollectionCounts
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
