package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.testsupport.core.module.BootstrapPlanFixtures;
import com.google.common.collect.ImmutableMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("BazaarUtilsModuleManager")
class BazaarUtilsModuleManagerTest {
    @Nested
    @DisplayName("Phase lifecycle & summary")
    class PhaseLifecycleAndSummary {
        @Test
        void completesEachPhaseBeforeConstructingNextPhase() {
            List<String> events = new ArrayList<>();
            EventBus eventBus = Mockito.mock(EventBus.class);
            Object preInitInstance = new Object();
            Object mainInstance = new Object();

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .onPhase(InitPhase.PRE_INIT, () -> {
                        events.add("create:PRE_INIT");
                        OnModuleInit init = () -> events.add("init:PRE_INIT");
                        return List.of(new ModuleEntry(preInitInstance, init, true));
                    })
                    .onPhase(InitPhase.MAIN, () -> {
                        events.add("create:MAIN");
                        OnModuleInit init = () -> events.add("init:MAIN");
                        return List.of(new ModuleEntry(mainInstance, init, false));
                    })
                    .onPhase(InitPhase.LATE_INIT, () -> {
                        events.add("create:LATE_INIT");
                        return List.of();
                    })
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            assertEquals(0, manager.totalCount());
            assertEquals(0, manager.phaseCounts().get(InitPhase.PRE_INIT));
            assertEquals(0, manager.phaseCounts().get(InitPhase.MAIN));
            assertEquals(0, manager.phaseCounts().get(InitPhase.LATE_INIT));
            assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Pending.class, manager.phaseState(InitPhase.PRE_INIT));

            manager.activate(InitPhase.PRE_INIT);

            assertEquals(List.of("create:PRE_INIT", "init:PRE_INIT"), events);
            assertTrue(manager.isPhaseActive(InitPhase.PRE_INIT));
            assertFalse(manager.isPhaseActive(InitPhase.MAIN));
            Mockito.verify(eventBus).register(preInitInstance);

            manager.activate(InitPhase.MAIN, InitPhase.LATE_INIT);

            assertEquals(
                    List.of("create:PRE_INIT", "init:PRE_INIT", "create:MAIN", "init:MAIN", "create:LATE_INIT"),
                    events
            );
            assertEquals(2, manager.totalCount());
            assertEquals(1, manager.phaseCounts().get(InitPhase.PRE_INIT));
            assertEquals(1, manager.phaseCounts().get(InitPhase.MAIN));
            assertEquals(0, manager.phaseCounts().get(InitPhase.LATE_INIT));
            assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Active.class, manager.phaseState(InitPhase.MAIN));
            Mockito.verify(eventBus, Mockito.never()).register(mainInstance);
        }

        @Test
        void reactivatingActivePhaseIsIdempotent() {
            List<String> calls = new ArrayList<>();
            EventBus eventBus = Mockito.mock(EventBus.class);

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .onPhase(InitPhase.PRE_INIT, () -> {
                        calls.add("create:PRE_INIT");
                        return List.of(new ModuleEntry(new Object(), () -> calls.add("init:PRE_INIT"), false));
                    })
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            manager.activate(InitPhase.PRE_INIT, InitPhase.PRE_INIT);
            manager.activate(InitPhase.PRE_INIT);

            assertEquals(List.of("create:PRE_INIT", "init:PRE_INIT"), calls);
        }

        @Test
        void exposesPlanSummaryDirectly() {
            BootstrapSummary summary = new BootstrapSummary(
                    ImmutableMap.of(InitPhase.PRE_INIT, 2, InitPhase.MAIN, 5, InitPhase.LATE_INIT, 1),
                    ImmutableMap.of("BazaarUtilsModule", 8),
                    ImmutableMap.of(String.class, 3)
            );
            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan().summary(summary).build();
            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, Mockito.mock(EventBus.class));

            assertSame(summary, manager.summary());
            assertEquals(8, manager.summary().totalBindings());
        }

        @Test
        void rejectsOutOfOrderActivation() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan().build();
            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);

            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.LATE_INIT));
            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.LATE_INIT, InitPhase.MAIN));
            assertInstanceOf(BazaarUtilsModuleManager.PhaseState.Pending.class, manager.phaseState(InitPhase.PRE_INIT));
            assertFalse(manager.isPhaseActive(InitPhase.MAIN));
        }
    }

    @Nested
    @DisplayName("RegistrationScope isolation")
    class RegistrationScopeIsolation {
        @Test
        void bindsConcreteInstanceDuringEventBusRegisterAndRestoresScopeAfterward() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            Object outer = new Object();
            Object first = new Object();
            Object second = new Object();
            List<Object> observed = new ArrayList<>();

            Mockito.doAnswer(invocation -> {
                observed.add(RegistrationScope.current().map(RegistrationScope::getInstance).orElse(null));
                return null;
            }).when(eventBus).register(Mockito.any());

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .in(InitPhase.PRE_INIT, first, null, true)
                    .in(InitPhase.PRE_INIT, second, null, true)
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);

            assertTrue(RegistrationScope.current().isEmpty());
            RegistrationScope.wrap(outer, () -> {
                manager.activate(InitPhase.PRE_INIT);
                assertSame(outer, RegistrationScope.current().orElseThrow().getInstance());
            });
            assertTrue(RegistrationScope.current().isEmpty());
            assertEquals(List.of(first, second), observed);
        }

        @Test
        void clearsRegistrationScopeWhenEventBusRegisterThrows() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            Object listener = new Object();
            AtomicReference<Optional<RegistrationScope>> insideFailure = new AtomicReference<>(Optional.empty());
            RuntimeException failure = new RuntimeException("register boom");

            Mockito.doAnswer(invocation -> {
                insideFailure.set(RegistrationScope.current());
                throw failure;
            }).when(eventBus).register(listener);

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .in(InitPhase.PRE_INIT, listener, null, true)
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            assertSame(failure, assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT)));
            assertSame(listener, insideFailure.get().orElseThrow().getInstance());
            assertTrue(RegistrationScope.current().isEmpty());
        }
    }

    @Nested
    @DisplayName("Failure rollback & lockout")
    class FailureRollbackAndLockout {
        @Test
        void rollsBackCurrentPhaseListenersInReverseOrderAndBlocksSubsequentPhases() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            List<Object> unregisterOrder = new ArrayList<>();
            Mockito.doAnswer(invocation -> {
                unregisterOrder.add(invocation.getArgument(0));
                return null;
            }).when(eventBus).unregister(Mockito.any());

            Object first = new Object();
            Object second = new Object();
            RuntimeException failure = new RuntimeException("boom");

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .in(InitPhase.PRE_INIT, first, null, true)
                    .in(InitPhase.PRE_INIT, second, null, true)
                    .in(InitPhase.PRE_INIT, new Object(), () -> {
                        throw failure;
                    }, false)
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            RuntimeException thrown = assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT));
            assertSame(failure, thrown);
            assertEquals(List.of(second, first), unregisterOrder);

            BazaarUtilsModuleManager.PhaseState.Failed failed = assertInstanceOf(
                    BazaarUtilsModuleManager.PhaseState.Failed.class,
                    manager.phaseState(InitPhase.PRE_INIT)
            );
            assertSame(failure, failed.cause());
            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.PRE_INIT));
        }

        @Test
        void attachesUnregisterFailureAsSuppressedAndContinuesRollback() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            Object first = new Object();
            Object second = new Object();
            RuntimeException primary = new RuntimeException("primary");
            RuntimeException rollbackFailure = new RuntimeException("unregister failed");
            List<Object> unregisterAttempts = new ArrayList<>();

            Mockito.doAnswer(invocation -> {
                Object target = invocation.getArgument(0);
                unregisterAttempts.add(target);
                if (target == second) {
                    throw rollbackFailure;
                }
                return null;
            }).when(eventBus).unregister(Mockito.any());

            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .in(InitPhase.PRE_INIT, first, null, true)
                    .in(InitPhase.PRE_INIT, second, null, true)
                    .in(InitPhase.PRE_INIT, new Object(), () -> {
                        throw primary;
                    }, false)
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            RuntimeException thrown = assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT));
            assertSame(primary, thrown);
            assertEquals(List.of(second, first), unregisterAttempts);
            assertEquals(1, thrown.getSuppressed().length);
            assertSame(rollbackFailure, thrown.getSuppressed()[0]);
        }

        @Test
        void recordsFailedStateWhenPhaseConstructionThrows() {
            EventBus eventBus = Mockito.mock(EventBus.class);
            RuntimeException constructionFailure = new RuntimeException("ctor boom");
            ModuleBootstrapPlan plan = BootstrapPlanFixtures.plan()
                    .onPhase(InitPhase.PRE_INIT, () -> {
                        throw constructionFailure;
                    })
                    .build();

            BazaarUtilsModuleManager manager = new BazaarUtilsModuleManager(plan, eventBus);
            RuntimeException thrown = assertThrows(RuntimeException.class, () -> manager.activate(InitPhase.PRE_INIT));
            assertSame(constructionFailure, thrown);

            BazaarUtilsModuleManager.PhaseState.Failed failed = assertInstanceOf(
                    BazaarUtilsModuleManager.PhaseState.Failed.class,
                    manager.phaseState(InitPhase.PRE_INIT)
            );
            assertSame(constructionFailure, failed.cause());
            assertThrows(IllegalStateException.class, () -> manager.activate(InitPhase.MAIN));
        }
    }
}
