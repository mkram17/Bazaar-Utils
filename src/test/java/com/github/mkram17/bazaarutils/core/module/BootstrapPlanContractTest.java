package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.HelpCommand;
import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.config.features.gui.OverlaysConfig;
import com.github.mkram17.bazaarutils.core.compat.CompatEntry;
import com.github.mkram17.bazaarutils.core.compat.CompatRegistry;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.lifecycle.OnRepoReady;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizer;
import com.github.mkram17.bazaarutils.features.notification.NotificationEngine;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.config.features.gui.OverlaysConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.core.compat.CompatFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.widgets.WidgetManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBus;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.UpdateReleaseSource;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.repolib.api.RepoAPI;
import com.google.common.collect.ImmutableListMultimap;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.events.base.EventBus;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("Compiled BazaarUtilsBootstrapPlan contract")
class BootstrapPlanContractTest {
    @Nested
    @DisplayName("Compiled bootstrap topology")
    class CompiledBootstrapTopology {
        @Test
        @SuppressWarnings("unchecked")
        void realPlanWiresAllModulesStereotypesCommandsBusesAndStopOrder() throws Exception {
            // Instantiate real BazaarUtilsBootstrapPlan BEFORE FabricRuntimeFixture installs mockConstruction.
            BazaarUtilsBootstrapPlan realPlan = new BazaarUtilsBootstrapPlan();

            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture()) {
                BootstrapSummary summary = realPlan.summary();
                assertEquals(38, summary.bindingsByPhase().get(InitPhase.PRE_INIT));
                assertEquals(104, summary.bindingsByPhase().get(InitPhase.MAIN));
                assertEquals(6, summary.bindingsByPhase().get(InitPhase.LATE_INIT));
                assertEquals(148, summary.totalBindings());

                assertEquals(21, summary.stereotypeCounts().get("Command"));
                assertEquals(10, summary.stereotypeCounts().get("DataSource"));
                assertEquals(11, summary.stereotypeCounts().get("DebugDump"));
                assertEquals(26, summary.stereotypeCounts().get("DeveloperTool"));
                assertEquals(8, summary.stereotypeCounts().get("ItemModifier"));
                assertEquals(5, summary.stereotypeCounts().get("NotificationChannel"));
                assertEquals(2, summary.stereotypeCounts().get("UpdateSource"));

                // Do NOT call onModuleInit() on PRE_INIT entries (CustomDataComponents registers against frozen registries).
                List<ModuleEntry> preInit = realPlan.createPhase(InitPhase.PRE_INIT);
                List<ModuleEntry> main = realPlan.createPhase(InitPhase.MAIN);
                List<ModuleEntry> lateInit = realPlan.createPhase(InitPhase.LATE_INIT);

                assertEquals(12, preInit.size());
                assertFalse(main.isEmpty());
                assertEquals(6, lateInit.size());

                // DebugDumps collects all 11 @DebugDump entries cleanly with GENERAL_TOPIC first.
                DebugDumps debugDumps = findInstance(main, DebugDumps.class);
                assertTrue(debugDumps.validationErrors().isEmpty(), () -> "DebugDumps errors: " + debugDumps.validationErrors());
                Method validateMethod = DebugDumps.class.getDeclaredMethod("validate", boolean.class);
                validateMethod.setAccessible(true);
                validateMethod.invoke(debugDumps, true);
                assertEquals(11, debugDumps.all().size());
                assertEquals(BazaarUtils.GENERAL_TOPIC, debugDumps.all().getFirst().topic());
                assertEquals(List.of(BazaarUtils.GENERAL_TOPIC.id()), debugDumps.baselineTopics());

                // NotificationEngine receives all 5 NotificationBusType channels.
                NotificationEngine engine = findInstance(main, NotificationEngine.class);
                Field busesField = NotificationEngine.class.getDeclaredField("buses");
                busesField.setAccessible(true);
                List<NotificationBus<?>> buses = (List<NotificationBus<?>>) busesField.get(engine);
                assertEquals(
                        EnumSet.allOf(NotificationBusType.class),
                        buses.stream().map(NotificationBus::type).collect(Collectors.toSet())
                );

                // ItemModifiers receives all 8 modifiers.
                ItemModifiers itemModifiers = findInstance(main, ItemModifiers.class);
                Field modifiersField = ItemModifiers.class.getDeclaredField("injectedModifiers");
                modifiersField.setAccessible(true);
                List<AbstractItemModifier> modifiers = (List<AbstractItemModifier>) modifiersField.get(itemModifiers);
                assertEquals(8, modifiers.size());

                // UpdateManager receives Modrinth first and GitHub as failover.
                UpdateManager updateManager = findInstance(main, UpdateManager.class);
                assertEquals(
                        List.of(UpdateRelease.SourceId.MODRINTH, UpdateRelease.SourceId.GITHUB),
                        updateManager.sources().stream().map(UpdateReleaseSource::id).toList()
                );

                // RootCommand receives all 21 commands; HelpCommand receives 20 (self-excluded) with acyclic parents.
                RootCommand rootCommand = findInstance(main, RootCommand.class);
                HelpCommand helpCommand = findInstance(main, HelpCommand.class);
                List<BazaarUtilsCommand> rootCommands = flattenCommands(rootCommand);
                List<BazaarUtilsCommand> helpCommands = flattenCommands(helpCommand);
                assertEquals(21, rootCommands.size());
                assertEquals(20, helpCommands.size());
                assertFalse(helpCommands.contains(helpCommand));
                assertAcyclicCommandParents(rootCommands);

                // OnClientStopping.Dispatcher reverses stopHooks so OffHeapFolderStorage.ON_STOPPING runs strictly last.
                OnClientStopping.Dispatcher stoppingDispatcher = findInstance(lateInit, OnClientStopping.Dispatcher.class);
                Field stopHooksField = OnClientStopping.Dispatcher.class.getDeclaredField("stopHooks");
                stopHooksField.setAccessible(true);
                List<OnClientStopping> stopHooks = (List<OnClientStopping>) stopHooksField.get(stoppingDispatcher);
                assertEquals(11, stopHooks.size());
                assertSame(OffHeapFolderStorage.ON_STOPPING, stopHooks.getLast());
            } finally {
                ErrorReport.setDefaultResolver(null);
            }
        }
    }

    @Nested
    @DisplayName("General debug dump & compat consumers")
    class GeneralDebugDumpAndCompatConsumers {
        @Test
        void generalDumpFormatsAllFourCompatStatusVariants() {
            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                Minecraft client = Mockito.mock(Minecraft.class);
                Mockito.when(client.getGameProfile())
                        .thenReturn(new GameProfile(UUID.fromString("00000000-0000-0000-0000-000000000001"), "TestPlayer"));
                minecraftMock.when(Minecraft::getInstance).thenReturn(client);

                CompatEntry<ContainerTopClearanceCompat> activeEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("active_mod")
                        .range(">=1.0.0")
                        .implName("ActiveCompat")
                        .returning(() -> 12)
                        .build();
                CompatEntry<ContainerTopClearanceCompat> absentEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("absent_mod")
                        .implName("AbsentCompat")
                        .returning(() -> 12)
                        .build();
                CompatEntry<ContainerTopClearanceCompat> mismatchEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("old_mod")
                        .range(">=2.0.0")
                        .implName("MismatchCompat")
                        .returning(() -> 12)
                        .build();
                CompatEntry<ContainerTopClearanceCompat> failedEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("broken_mod")
                        .implName("FailedCompat")
                        .failingWith(new IllegalStateException("compat boom"))
                        .build();

                CompatRegistry registry = CompatFixtures.registry(
                        List.of(activeEntry, absentEntry, mismatchEntry, failedEntry),
                        Map.of(
                                "active_mod", CompatFixtures.version("1.4.0"),
                                "old_mod", CompatFixtures.version("1.0.0"),
                                "broken_mod", CompatFixtures.version("1.0.0")
                        )
                );

                DebugDumpEntry.Live generalEntry = (DebugDumpEntry.Live) BazaarUtils.generalDump(registry);
                DebugDumps dumps = new DebugDumps(List.of(generalEntry));
                String body = dumps.build(generalEntry).toPlainBody();

                assertTrue(body.contains("active_mod/ActiveCompat=Active(active_mod 1.4.0)"), body);
                assertTrue(body.contains("absent_mod/AbsentCompat=ModAbsent(absent_mod)"), body);
                assertTrue(body.contains("old_mod/MismatchCompat=VersionMismatch(old_mod 1.0.0 !~ >=2.0.0)"), body);
                assertTrue(body.contains("broken_mod/FailedCompat=Failed(broken_mod: IllegalStateException: compat boom)"), body);
                assertTrue(body.contains("Extensions: "), body);
                assertTrue(body.contains("Modules: "), body);
                assertFalse(body.contains("Stereotypes:"), body);
                assertFalse(body.contains("Wired Lists:"), body);
            } finally {
                ErrorReport.setDefaultResolver(null);
            }
        }

        @Test
        void bazaarLimitsVisualizerUsesDefaultClearanceOrActiveCompat() {
            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 OverlaysConfigFixture overlays = new OverlaysConfigFixture();
                 MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
                 MockedStatic<WidgetManager> widgetManager = Mockito.mockStatic(WidgetManager.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                Minecraft client = Mockito.mock(Minecraft.class);
                Mockito.when(client.getGameProfile())
                        .thenReturn(new GameProfile(UUID.fromString("00000000-0000-0000-0000-000000000001"), "TestPlayer"));
                minecraftMock.when(Minecraft::getInstance).thenReturn(client);
                overlays.setBazaarLimitsVisualizerEnabled(true);
                widgetManager.when(() -> WidgetManager.getScreenDimensions(BazaarScreenType.MAIN_PAGE))
                        .thenReturn(Optional.of(new WidgetManager.ScreenWidgetDimensions(100, 120, 176)));

                CompatRegistry emptyCompat = CompatFixtures.registry(List.of(), Map.of());
                BazaarLimitsVisualizer defaultVisualizer = new BazaarLimitsVisualizer(emptyCompat);
                List<? extends AbstractWidget> defaultWidgets = defaultVisualizer.createWidgets();
                assertEquals(2, defaultWidgets.size());
                assertEquals(120 - ContainerTopClearanceCompat.DEFAULT_CLEARANCE_PX - 20, defaultWidgets.getFirst().getY());

                CompatEntry<ContainerTopClearanceCompat> compatEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("skyblocker")
                        .implName("SkyblockerClearance")
                        .returning(() -> 18)
                        .build();
                CompatRegistry activeCompat = CompatFixtures.registry(
                        List.of(compatEntry),
                        Map.of("skyblocker", CompatFixtures.version("6.0.0"))
                );
                BazaarLimitsVisualizer compatVisualizer = new BazaarLimitsVisualizer(activeCompat);
                List<? extends AbstractWidget> compatWidgets = compatVisualizer.createWidgets();
                assertEquals(2, compatWidgets.size());
                assertEquals(120 - 18 - 20, compatWidgets.getFirst().getY());

                CompatEntry<ContainerTopClearanceCompat> tallerCompatEntry = CompatFixtures.entry(ContainerTopClearanceCompat.class)
                        .modId("other_hud")
                        .priority(10)
                        .implName("OtherHudClearance")
                        .returning(() -> 30)
                        .build();
                CompatRegistry multiCompat = CompatFixtures.registry(
                        List.of(compatEntry, tallerCompatEntry),
                        Map.of(
                                "skyblocker", CompatFixtures.version("6.0.0"),
                                "other_hud", CompatFixtures.version("1.0.0")
                        )
                );
                BazaarLimitsVisualizer multiVisualizer = new BazaarLimitsVisualizer(multiCompat);
                List<? extends AbstractWidget> multiWidgets = multiVisualizer.createWidgets();
                assertEquals(2, multiWidgets.size());
                assertEquals(120 - 30 - 20, multiWidgets.getFirst().getY());
            }
        }
    }

    @Nested
    @DisplayName("OnRepoReady.Dispatcher lifecycle")
    class OnRepoReadyDispatcherLifecycle {
        @Test
        void marshalsOntoClientThreadDeduplicatesIsolatesFailuresAndHandlesNonSuccessStatus() throws Exception {
            Field scheduledField = OnRepoReady.Dispatcher.class.getDeclaredField("SCHEDULED");
            Field readyField = OnRepoReady.Dispatcher.class.getDeclaredField("READY");
            scheduledField.setAccessible(true);
            readyField.setAccessible(true);
            AtomicBoolean scheduled = (AtomicBoolean) scheduledField.get(null);
            AtomicBoolean ready = (AtomicBoolean) readyField.get(null);
            boolean prevScheduled = scheduled.getAndSet(false);
            boolean prevReady = ready.getAndSet(false);

            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                List<Runnable> queued = new ArrayList<>();
                Minecraft client = Mockito.mock(Minecraft.class);
                Mockito.doAnswer(invocation -> {
                    queued.add(invocation.getArgument(0, Runnable.class));
                    return null;
                }).when(client).execute(Mockito.any(Runnable.class));
                minecraftMock.when(Minecraft::getInstance).thenReturn(client);

                List<RepoStatus> observed = new ArrayList<>();
                OnRepoReady.Dispatcher dispatcher = new OnRepoReady.Dispatcher(List.of(
                        status -> {
                            observed.add(status);
                            throw new IllegalStateException("repo hook boom");
                        },
                        observed::add
                ));

                // Drive the private RepoEventBridge on an isolated local EventBus to avoid global listener leaks.
                Class<?> bridgeClass = Class.forName(OnRepoReady.Dispatcher.class.getName() + "$RepoEventBridge");
                Constructor<?> bridgeCtor = bridgeClass.getDeclaredConstructor(OnRepoReady.Dispatcher.class);
                bridgeCtor.setAccessible(true);
                Object bridge = bridgeCtor.newInstance(dispatcher);
                EventBus localBus = new EventBus();
                localBus.register(bridge);

                RepoStatusEvent failedEvent = Mockito.mock(RepoStatusEvent.class);
                Mockito.when(failedEvent.getStatus()).thenReturn(RepoStatus.FAILED);
                RepoStatusEvent successEvent = Mockito.mock(RepoStatusEvent.class);
                Mockito.when(successEvent.getStatus()).thenReturn(RepoStatus.SUCCESS);

                localBus.post(failedEvent, null, null);
                localBus.post(successEvent, null, null);

                assertEquals(1, queued.size());
                assertFalse(OnRepoReady.isReady());

                queued.getFirst().run();
                assertTrue(OnRepoReady.isReady());
                assertEquals(List.of(RepoStatus.FAILED, RepoStatus.FAILED), observed);

                localBus.unregister(bridge);
            } finally {
                scheduled.set(prevScheduled);
                ready.set(prevReady);
            }
        }

        @Test
        void catchesUpWhenRepoIsAlreadyInitializedWithoutRunningSynchronously() throws Exception {
            Field scheduledField = OnRepoReady.Dispatcher.class.getDeclaredField("SCHEDULED");
            Field readyField = OnRepoReady.Dispatcher.class.getDeclaredField("READY");
            scheduledField.setAccessible(true);
            readyField.setAccessible(true);
            AtomicBoolean scheduled = (AtomicBoolean) scheduledField.get(null);
            AtomicBoolean ready = (AtomicBoolean) readyField.get(null);
            boolean prevScheduled = scheduled.getAndSet(false);
            boolean prevReady = ready.getAndSet(false);

            try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
                 TestEventBusFixture eventBus = new TestEventBusFixture();
                 MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
                 MockedStatic<RepoAPI> repoApiMock = Mockito.mockStatic(RepoAPI.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                AtomicReference<Runnable> queued = new AtomicReference<>();
                Minecraft client = Mockito.mock(Minecraft.class);
                Mockito.doAnswer(invocation -> {
                    queued.set(invocation.getArgument(0, Runnable.class));
                    return null;
                }).when(client).execute(Mockito.any(Runnable.class));
                minecraftMock.when(Minecraft::getInstance).thenReturn(client);
                repoApiMock.when(RepoAPI::isInitialized).thenReturn(true);

                List<RepoStatus> observed = new ArrayList<>();
                OnRepoReady.Dispatcher dispatcher = new OnRepoReady.Dispatcher(List.of(observed::add));
                dispatcher.onModuleInit();

                assertNotNull(queued.get());
                assertFalse(OnRepoReady.isReady());
                assertTrue(observed.isEmpty());

                queued.get().run();
                assertTrue(OnRepoReady.isReady());
                assertEquals(List.of(RepoStatus.SUCCESS), observed);
            } finally {
                scheduled.set(prevScheduled);
                ready.set(prevReady);
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static <T> T findInstance(List<ModuleEntry> entries, Class<T> type) {
        return entries.stream()
                .map(ModuleEntry::instance)
                .filter(type::isInstance)
                .map(type::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing module instance of type " + type.getName()));
    }

    @SuppressWarnings("unchecked")
    private static List<BazaarUtilsCommand> flattenCommands(Object holder) throws Exception {
        Field topField = holder.getClass().getDeclaredField("topLevelCommands");
        Field childrenField = holder.getClass().getDeclaredField("childrenByParent");
        topField.setAccessible(true);
        childrenField.setAccessible(true);

        List<BazaarUtilsCommand> top = (List<BazaarUtilsCommand>) topField.get(holder);
        var children = (ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand>)
                childrenField.get(holder);

        List<BazaarUtilsCommand> all = new ArrayList<>(top);
        all.addAll(children.values());
        return all;
    }

    private static void assertAcyclicCommandParents(List<BazaarUtilsCommand> commands) {
        Map<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> byClass = commands.stream()
                .collect(Collectors.toMap(BazaarUtilsCommand::getClass, cmd -> cmd));
        for (BazaarUtilsCommand command : commands) {
            Set<Class<?>> visited = new HashSet<>();
            Class<? extends BazaarUtilsCommand> current = command.getClass();
            while (current != null) {
                assertTrue(visited.add(current), "Command parent cycle involving " + current.getName());
                BazaarUtilsCommand node = byClass.get(current);
                assertNotNull(node, "Missing parent command binding for " + current.getName());
                current = node.parentCommand();
            }
        }
    }
}
