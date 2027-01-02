package com.github.mkram17.bazaarutils.testsupport.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BootstrapSummary;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.core.module.ModuleBootstrapPlan;
import com.github.mkram17.bazaarutils.core.module.ModuleEntry;

import com.google.common.collect.ImmutableList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Fluent test fixture for constructing deterministic {@link ModuleBootstrapPlan} instances. */
public final class BootstrapPlanFixtures {
    private BootstrapPlanFixtures() {}

    public static @NotNull PlanBuilder plan() {
        return new PlanBuilder();
    }

    public static final class PlanBuilder {
        private final Map<InitPhase, List<ModuleEntry>> entriesByPhase = new EnumMap<>(InitPhase.class);
        private final Map<InitPhase, Supplier<List<ModuleEntry>>> phaseSuppliers = new EnumMap<>(InitPhase.class);

        private BootstrapSummary summary = BootstrapSummary.EMPTY;

        private PlanBuilder() {}

        public @NotNull PlanBuilder in(@NotNull InitPhase phase, @NotNull Object instance) {
            return in(phase, instance, null, false);
        }

        public @NotNull PlanBuilder in(
                @NotNull InitPhase phase,
                @NotNull Object instance,
                @Nullable OnModuleInit initHook,
                boolean hasEventBusSubscriptions
        ) {
            entriesByPhase.computeIfAbsent(phase, ignored -> new ArrayList<>())
                    .add(new ModuleEntry(instance, initHook, hasEventBusSubscriptions));
            return this;
        }

        public @NotNull PlanBuilder onPhase(
                @NotNull InitPhase phase,
                @NotNull Supplier<List<ModuleEntry>> supplier
        ) {
            phaseSuppliers.put(phase, supplier);
            return this;
        }

        public @NotNull PlanBuilder summary(@NotNull BootstrapSummary summary) {
            this.summary = summary;
            return this;
        }

        public @NotNull ModuleBootstrapPlan build() {
            Map<InitPhase, ImmutableList<ModuleEntry>> frozenEntries = new EnumMap<>(InitPhase.class);
            for (var entry : entriesByPhase.entrySet()) {
                frozenEntries.put(entry.getKey(), ImmutableList.copyOf(entry.getValue()));
            }

            Map<InitPhase, Supplier<List<ModuleEntry>>> frozenSuppliers = new EnumMap<>(phaseSuppliers);
            BootstrapSummary capturedSummary = summary;

            return new ModuleBootstrapPlan() {
                @Override
                public @NotNull ImmutableList<ModuleEntry> createPhase(@NotNull InitPhase phase) {
                    Supplier<List<ModuleEntry>> supplier = frozenSuppliers.get(phase);
                    if (supplier != null) {
                        return ImmutableList.copyOf(supplier.get());
                    }

                    return frozenEntries.getOrDefault(phase, ImmutableList.of());
                }

                @Override
                public @NotNull BootstrapSummary summary() {
                    return capturedSummary;
                }
            };
        }
    }
}
