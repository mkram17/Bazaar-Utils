package com.github.mkram17.bazaarutils.core.module;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.HelpCommand;
import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.commands.debug.developer.DeveloperCommands;
import com.github.mkram17.bazaarutils.commands.orders.OrdersCommands;
import com.github.mkram17.bazaarutils.commands.registry.RegistryCommands;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.module.generated.BazaarUtilsBootstrapPlan;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.features.notification.NotificationEngine;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBus;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.UpdateReleaseSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("Compiled BazaarUtilsBootstrapPlan contract")
class BootstrapPlanContractTest {
    @Test
    void realPlanWiresAllModulesStereotypesCommandsBusesAndStopOrder() {
        // Instantiate real BazaarUtilsBootstrapPlan BEFORE FabricRuntimeFixture installs mockConstruction.
        BazaarUtilsBootstrapPlan realPlan = new BazaarUtilsBootstrapPlan();

        try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
             TestEventBusFixture eventBus = new TestEventBusFixture()) {
            BootstrapSummary summary = realPlan.summary();
            for (InitPhase phase : InitPhase.values()) {
                int phaseBindings = summary.bindingsByPhase().getOrDefault(phase, 0);
                assertTrue(phaseBindings > 0, () -> "Expected non-empty bindings for phase " + phase);
            }
            assertEquals(
                    summary.bindingsByPhase().values().stream().mapToInt(Integer::intValue).sum(),
                    summary.totalBindings()
            );
            assertFalse(summary.injectedCollectionCounts().isEmpty());

            // Do NOT call onModuleInit() on PRE_INIT entries (renderer providers and storage touch live runtime state).
            List<ModuleEntry> preInit = realPlan.createPhase(InitPhase.PRE_INIT);
            List<ModuleEntry> main = realPlan.createPhase(InitPhase.MAIN);
            List<ModuleEntry> lateInit = realPlan.createPhase(InitPhase.LATE_INIT);

            assertFalse(preInit.isEmpty());
            assertFalse(main.isEmpty());
            assertFalse(lateInit.isEmpty());

            // DebugDumps validates cleanly with GENERAL_TOPIC first and as the sole baseline topic.
            DebugDumps debugDumps = findInstance(main, DebugDumps.class);
            assertTrue(debugDumps.validationErrors().isEmpty(), () -> "DebugDumps errors: " + debugDumps.validationErrors());
            assertFalse(debugDumps.all().isEmpty());
            assertEquals(BazaarUtils.GENERAL_TOPIC, debugDumps.all().getFirst().topic());
            assertEquals(List.of(BazaarUtils.GENERAL_TOPIC.id()), debugDumps.baselineTopics());

            // NotificationEngine receives every NotificationBusType channel.
            NotificationEngine engine = findInstance(main, NotificationEngine.class);
            List<NotificationBus<?>> buses = engine.buses();
            assertEquals(
                    EnumSet.allOf(NotificationBusType.class),
                    buses.stream().map(NotificationBus::type).collect(Collectors.toSet())
            );

            // ItemModifiers receives injected modifiers.
            ItemModifiers itemModifiers = findInstance(main, ItemModifiers.class);
            List<AbstractItemModifier> modifiers = itemModifiers.modifiers();
            assertFalse(modifiers.isEmpty());

            // UpdateManager receives Modrinth first and GitHub as failover.
            UpdateManager updateManager = findInstance(main, UpdateManager.class);
            assertEquals(
                    List.of(UpdateRelease.SourceId.MODRINTH, UpdateRelease.SourceId.GITHUB),
                    updateManager.sources().stream().map(UpdateReleaseSource::id).toList()
            );

            // RootCommand includes HelpCommand; HelpCommand excludes itself; command bindings are unique.
            RootCommand rootCommand = findInstance(main, RootCommand.class);
            HelpCommand helpCommand = findInstance(main, HelpCommand.class);
            List<BazaarUtilsCommand> rootCommands = rootCommand.commands();
            List<BazaarUtilsCommand> helpCommands = helpCommand.commands();
            assertFalse(rootCommands.isEmpty());
            assertTrue(rootCommands.contains(helpCommand));
            assertFalse(helpCommands.contains(helpCommand));
            assertEquals(rootCommands.size() - 1, helpCommands.size());
            assertUniqueCommandBindings(rootCommands);

            // Command groups receive injected nested @Subcommand children.
            assertFalse(findInstance(main, OrdersCommands.class).children().isEmpty());
            assertFalse(findInstance(main, DeveloperCommands.class).children().isEmpty());
            assertFalse(findInstance(main, RegistryCommands.class).children().isEmpty());

            // BazaarDataSource.Source stereotype bindings are wired into the plan.
            int dataSources = summary.stereotypeCounts().getOrDefault(BazaarDataSource.Source.class.getSimpleName(), 0);
            if (dataSources == 0) {
                dataSources = summary.stereotypeCounts().entrySet().stream()
                        .filter(entry -> entry.getKey().endsWith("BazaarDataSource.Source") || entry.getKey().endsWith("$Source"))
                        .mapToInt(Map.Entry::getValue)
                        .sum();
            }
            assertTrue(dataSources > 0, () -> "Expected BazaarDataSource.Source bindings in summary: " + summary.stereotypeCounts());

            // OnClientStopping.Dispatcher reverses stopHooks so OffHeapFolderStorage.ON_STOPPING runs strictly last.
            OnClientStopping.Dispatcher stoppingDispatcher = findInstance(lateInit, OnClientStopping.Dispatcher.class);
            List<OnClientStopping> stopHooks = stoppingDispatcher.stopHooks();
            assertFalse(stopHooks.isEmpty());
            assertSame(OffHeapFolderStorage.ON_STOPPING, stopHooks.getLast());
        } finally {
            ErrorReport.setDefaultResolver(null);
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

    private static void assertUniqueCommandBindings(List<BazaarUtilsCommand> commands) {
        Set<Class<?>> seen = new HashSet<>();
        for (BazaarUtilsCommand command : commands) {
            assertTrue(seen.add(command.getClass()), "Duplicate command binding for " + command.getClass().getName());
        }
    }
}
