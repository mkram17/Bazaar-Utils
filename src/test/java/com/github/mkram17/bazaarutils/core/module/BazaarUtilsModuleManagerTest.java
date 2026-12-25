package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BazaarUtilsModuleManagerTest {
    @Test
    void completesEachPhaseBeforeConstructingNextPhase() {
        List<String> events = new ArrayList<>();
        EventBus eventBus = Mockito.mock(EventBus.class);
        Object preInitInstance = new Object();
        Object mainInstance = new Object();

        ModuleBootstrapPlan plan = phase -> switch (phase) {
            case PRE_INIT -> {
                events.add("create:PRE_INIT");
                OnModuleInit init = () -> events.add("init:PRE_INIT");
                yield List.of(new ModuleEntry(preInitInstance, init, true));
            }
            case MAIN -> {
                events.add("create:MAIN");
                OnModuleInit init = () -> events.add("init:MAIN");
                yield List.of(new ModuleEntry(mainInstance, init, false));
            }
            case LATE_INIT -> {
                events.add("create:LATE_INIT");
                yield List.of();
            }
        };

        BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
        manager.activate(InitPhase.PRE_INIT);

        assertEquals(List.of("create:PRE_INIT", "init:PRE_INIT"), events);
        assertTrue(manager.isPhaseActive(InitPhase.PRE_INIT));
        assertFalse(manager.isPhaseActive(InitPhase.MAIN));
        Mockito.verify(eventBus).register(preInitInstance);

        manager.activate(InitPhase.MAIN, InitPhase.LATE_INIT);

        assertEquals(
                List.of("create:PRE_INIT", "init:PRE_INIT", "create:MAIN", "init:MAIN", "create:LATE_INIT"),
                events);
        assertEquals(2, manager.totalCount());
        assertEquals(1, manager.phaseCounts().get(InitPhase.PRE_INIT));
        assertEquals(1, manager.phaseCounts().get(InitPhase.MAIN));
        assertEquals(0, manager.phaseCounts().get(InitPhase.LATE_INIT));
        Mockito.verify(eventBus, Mockito.never()).register(mainInstance);
    }

    @Test
    void reactivatingActivePhaseIsIdempotent() {
        List<String> calls = new ArrayList<>();
        EventBus eventBus = Mockito.mock(EventBus.class);

        ModuleBootstrapPlan plan = phase -> {
            calls.add("create:" + phase);
            return List.of(new ModuleEntry(new Object(), () -> calls.add("init:" + phase), false));
        };

        BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
        manager.activate(InitPhase.PRE_INIT, InitPhase.PRE_INIT);

        assertEquals(List.of("create:PRE_INIT", "init:PRE_INIT"), calls);
    }

    @Test
    void rejectsOutOfOrderActivation() {
        EventBus eventBus = Mockito.mock(EventBus.class);
        ModuleBootstrapPlan plan = phase -> List.of();
        BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);

        assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.LATE_INIT));
        assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
        assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.LATE_INIT, InitPhase.MAIN));
        assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Pending.class, manager.phaseState(InitPhase.PRE_INIT));
    }

    @Test
    void rollsBackCurrentPhaseListenersAndBlocksSubsequentPhasesOnFailure() {
        EventBus eventBus = Mockito.mock(EventBus.class);
        List<Object> unregisterOrder = new ArrayList<>();
        Mockito.doAnswer(invocation -> {
            unregisterOrder.add(invocation.getArgument(0));

            return null;
        }).when(eventBus).unregister(Mockito.any());

        Object first = new Object();
        Object second = new Object();
        RuntimeException failure = new RuntimeException("boom");

        ModuleBootstrapPlan plan = phase -> switch (phase) {
            case PRE_INIT -> List.of(
                    new ModuleEntry(first, null, true),
                    new ModuleEntry(second, null, true),
                    new ModuleEntry(new Object(), () -> { throw failure; }, false)
            );
            case MAIN, LATE_INIT -> List.of();
        };

        BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT));
        assertEquals(failure, thrown);
        assertEquals(List.of(second, first), unregisterOrder);

        BazaarUtilsModuleManager.PhaseState state = manager.phaseState(InitPhase.PRE_INIT);
        BazaarUtilsModuleManager.PhaseState.Failed failed = assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Failed.class, state);
        assertEquals(failure, failed.cause());

        assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
    }

    @Test
    void recordsFailedStateWhenPhaseConstructionThrows() {
        EventBus eventBus = Mockito.mock(EventBus.class);
        RuntimeException constructionFailure = new RuntimeException("ctor boom");
        ModuleBootstrapPlan plan = phase -> {
            if (phase == InitPhase.PRE_INIT) {
                throw constructionFailure;
            }

            return List.of();
        };

        BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
        RuntimeException thrown = assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT));
        assertEquals(constructionFailure, thrown);

        BazaarUtilsModuleManager.PhaseState.Failed failed =
                assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Failed.class, manager.phaseState(InitPhase.PRE_INIT));
        assertEquals(constructionFailure, failed.cause());
        assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
    }
}
