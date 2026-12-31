package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

/**
 * Synchronized monotonic phase state machine owning deterministic module construction,
 * {@code OnModuleInit} execution, and {@link EventBus} registration per {@link InitPhase}.
 *
 * <p>Performs zero runtime reflection or {@code instanceof} scanning: generated
 * {@link ModuleBootstrapPlan} binds {@code OnModuleInit} and EventBus metadata at compile time.
 */
@NullMarked
public final class BazaarUtilsModuleManager {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarUtilsModuleManager.class);

    private final ModuleBootstrapPlan plan;
    private final EventBus eventBus;
    private final EnumMap<InitPhase, PhaseState> phaseStates = new EnumMap<>(InitPhase.class);

    public BazaarUtilsModuleManager(ModuleBootstrapPlan plan, EventBus eventBus) {
        this.plan = plan;
        this.eventBus = eventBus;
        for (InitPhase phase : InitPhase.values()) {
            this.phaseStates.put(phase, new PhaseState.Pending());
        }
    }

    /**
     * Activates one or more phases in order under one synchronized monitor. Each phase runs
     * strictly once, after all preceding enum phases are {@link PhaseState.Active}. On failure,
     * unregisters listeners registered during the failing phase in reverse order, records
     * {@link PhaseState.Failed}, and rethrows the original failure.
     */
    public synchronized void activate(InitPhase first, InitPhase... rest) {
        activatePhase(first);
        for (InitPhase phase : rest) {
            activatePhase(phase);
        }
    }

    public BootstrapSummary summary() {
        return plan.summary();
    }

    public synchronized PhaseState phaseState(InitPhase phase) {
        return phaseStates.get(phase);
    }

    public synchronized boolean isPhaseActive(InitPhase phase) {
        return phaseStates.get(phase) instanceof PhaseState.Active;
    }

    public synchronized ImmutableMap<InitPhase, Integer> phaseCounts() {
        ImmutableMap.Builder<InitPhase, Integer> counts = ImmutableMap.builder();
        for (InitPhase phase : InitPhase.values()) {
            int count = phaseStates.get(phase) instanceof PhaseState.Active active ? active.entries().size() : 0;
            counts.put(phase, count);
        }

        return counts.build();
    }

    public synchronized int totalCount() {
        int total = 0;
        for (PhaseState state : phaseStates.values()) {
            if (state instanceof PhaseState.Active active) {
                total += active.entries().size();
            }
        }

        return total;
    }

    private void activatePhase(InitPhase phase) {
        if (phaseStates.get(phase) instanceof PhaseState.Active) {
            return;
        }

        for (InitPhase candidate : InitPhase.values()) {
            if (phaseStates.get(candidate) instanceof PhaseState.Failed) {
                throw new IllegalStateException("Cannot activate " + phase + " after prior phase failure in " + candidate);
            }
        }

        for (InitPhase candidate : InitPhase.values()) {
            if (candidate.ordinal() < phase.ordinal() && !(phaseStates.get(candidate) instanceof PhaseState.Active)) {
                throw new IllegalStateException("Cannot activate " + phase + " before " + candidate);
            }
        }

        List<Object> registeredInPhase = new ArrayList<>();
        try {
            ImmutableList<ModuleEntry> entries = ImmutableList.copyOf(plan.createPhase(phase));
            for (ModuleEntry entry : entries) {
                OnModuleInit initHook = entry.initHook();
                if (initHook != null) {
                    initHook.onModuleInit();
                }

                if (entry.hasEventBusSubscriptions()) {
                    RegistrationScope.wrap(entry.instance(), () -> eventBus.register(entry.instance()));
                    registeredInPhase.add(entry.instance());
                }
            }

            phaseStates.put(phase, new PhaseState.Active(entries));
            LOG.info("Activated {} phase ({} module(s), {} EventBus listener(s))",
                    phase, entries.size(), registeredInPhase.size());
        } catch (Throwable throwable) {
            for (Object instance : registeredInPhase.reversed()) {
                try {
                    eventBus.unregister(instance);
                } catch (Throwable unregisterFailure) {
                    throwable.addSuppressed(unregisterFailure);
                }
            }

            phaseStates.put(phase, new PhaseState.Failed(throwable));
            throw throwable;
        }
    }

    public sealed interface PhaseState permits PhaseState.Pending, PhaseState.Active, PhaseState.Failed {
        record Pending() implements PhaseState {}

        record Active(ImmutableList<ModuleEntry> entries) implements PhaseState {}

        record Failed(Throwable cause) implements PhaseState {}
    }
}
