package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.commands.activity.ActivityCommands;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.BazaarUtilsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Command hierarchy & routing")
class CommandHierarchyTest {
    @BeforeAll
    static void bootstrapRegistries() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Tree flattening")
    class TreeFlattening {
        @Test
        void flattensTopLevelCommandsAndNestedChildrenDepthFirst() {
            ChildCmd child = new ChildCmd(true);
            ParentCmd parent = new ParentCmd(true, List.of(child));
            PlainCmd plain = new PlainCmd();

            assertEquals(List.of(parent, child, plain), BazaarUtilsCommand.flatten(List.of(parent, plain)));
            assertEquals(List.of(child), parent.children());
            assertTrue(plain.children().isEmpty());
        }
    }

    @Nested
    @DisplayName("Brigadier mounting, aliases & gating")
    class BrigadierMountingAndGating {
        @Test
        void mountsAliasesAndNestedChildrenInBrigadierDispatcher() throws CommandSyntaxException {
            AtomicBoolean childExecuted = new AtomicBoolean(false);
            ChildCmd child = new ChildCmd(true, () -> childExecuted.set(true));
            ParentCmd parent = new ParentCmd(true, List.of(child));

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            parent.getCommandBuilders().forEach(dispatcher::register);

            FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);
            assertEquals(1, dispatcher.execute("parent child", source));
            assertTrue(childExecuted.get());

            childExecuted.set(false);
            assertEquals(1, dispatcher.execute("p child", source));
            assertTrue(childExecuted.get());

            childExecuted.set(false);
            assertEquals(1, dispatcher.execute("parent c", source));
            assertTrue(childExecuted.get());
        }

        @Test
        void composesShouldRegisterWithCustomRequiresPredicate() throws CommandSyntaxException {
            AtomicBoolean dynamicEnabled = new AtomicBoolean(false);
            AtomicBoolean customAllowed = new AtomicBoolean(true);
            AtomicBoolean executed = new AtomicBoolean(false);

            RootCommand.Child gated = new RootCommand.Child() {
                @Override
                public String getCommandName() {
                    return "gated";
                }

                @Override
                public boolean shouldRegister() {
                    return dynamicEnabled.get();
                }

                @Override
                public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
                        LiteralArgumentBuilder<FabricClientCommandSource> base
                ) {
                    return base.requires(source -> customAllowed.get()).executes(context -> {
                        executed.set(true);
                        return 1;
                    });
                }
            };

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            gated.getCommandBuilders().forEach(dispatcher::register);
            FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);

            var node = dispatcher.getRoot().getChild("gated");
            assertNotNull(node);
            assertFalse(node.getRequirement().test(source));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("gated", source));

            dynamicEnabled.set(true);
            customAllowed.set(false);
            assertFalse(node.getRequirement().test(source));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("gated", source));

            customAllowed.set(true);
            assertTrue(node.getRequirement().test(source));
            assertEquals(1, dispatcher.execute("gated", source));
            assertTrue(executed.get());
        }

        @Test
        void activityCommandsRegistrationFollowsDeveloperMode() {
            ActivityCommands commands = new ActivityCommands(List.of());
            try (BazaarUtilsConfigFixture config = new BazaarUtilsConfigFixture()) {
                config.setDeveloperMode(false);
                assertFalse(commands.shouldRegister());

                config.setDeveloperMode(true);
                assertTrue(commands.shouldRegister());
            }
        }
    }

    @Nested
    @DisplayName("HelpCommand & RootCommand")
    class HelpAndRootCommands {
        @RegisterExtension
        final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

        @Test
        void helpCommandListsRegisteredCommandsAndSkipsGatedSubtrees() throws CommandSyntaxException {
            ChildCmd visibleChild = new ChildCmd(true);
            HiddenChildCmd hiddenChild = new HiddenChildCmd();
            ParentCmd visibleParent = new ParentCmd(true, List.of(visibleChild, hiddenChild));
            HiddenParentCmd hiddenParent = new HiddenParentCmd(List.of(new ChildOfHiddenParentCmd()));

            HelpCommand help = new HelpCommand(List.of(visibleParent, hiddenParent));

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            help.getCommandBuilders().forEach(dispatcher::register);

            try (PlayerChatFixture chat = new PlayerChatFixture()) {
                dispatcher.execute("help", Mockito.mock(FabricClientCommandSource.class));

                assertEquals(1, chat.infoMessages().size());
                String body = chat.infoMessages().getFirst().text();
                assertTrue(body.contains("/bu help - Lists all available commands."));
                assertTrue(body.contains("/bu parent - Parent description"));
                assertTrue(body.contains("/bu parent child - Child description"));
                assertFalse(body.contains("hidden-child"));
                assertFalse(body.contains("hidden-parent"));
                assertFalse(body.contains("under-hidden"));
            }
        }

        @Test
        void rootCommandOpensConfigGuiForPrimaryAndAliasNames() throws CommandSyntaxException {
            RootCommand root = new RootCommand(List.of(new ParentCmd(true, List.of())));

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            dispatcher.register(root.buildRootLiteral("bazaarutils"));
            dispatcher.register(root.buildRootLiteral("bu"));

            FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);
            try (MockedStatic<BazaarUtilsConfig> config = Mockito.mockStatic(
                    BazaarUtilsConfig.class,
                    Mockito.withSettings().defaultAnswer(Mockito.CALLS_REAL_METHODS))) {
                config.when(BazaarUtilsConfig::open).thenAnswer(invocation -> null);
                assertEquals(1, dispatcher.execute("bazaarutils", source));
                assertEquals(1, dispatcher.execute("bu", source));
                config.verify(BazaarUtilsConfig::open, Mockito.times(2));
            }
        }

        @Test
        void refreshCommandsGuardsNullConnectionAndIllegalState() {
            minecraft.runTasksImmediately(true);

            try (MockedStatic<ClientCommands> clientCommandsMock = Mockito.mockStatic(
                    ClientCommands.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                Mockito.when(minecraft.client().getConnection()).thenReturn(null);
                RootCommand.refreshCommands();
                clientCommandsMock.verifyNoInteractions();

                ClientPacketListener connection = Mockito.mock(ClientPacketListener.class);
                Mockito.when(minecraft.client().getConnection()).thenReturn(connection);
                clientCommandsMock.when(ClientCommands::refreshCommandCompletions)
                        .thenThrow(new IllegalStateException("commands packet not arrived"));
                RootCommand.refreshCommands();
                clientCommandsMock.verify(ClientCommands::refreshCommandCompletions);
            }
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class ChildCmd implements BazaarUtilsCommand {
        private final boolean enabled;
        private final Runnable onExecute;

        private ChildCmd(boolean enabled, Runnable onExecute) {
            this.enabled = enabled;
            this.onExecute = onExecute;
        }

        private ChildCmd(boolean enabled) {
            this(enabled, () -> {});
        }

        @Override
        public String getCommandName() {
            return "child";
        }

        @Override
        public List<String> getAliases() {
            return List.of("c");
        }

        @Override
        public Component getDescription() {
            return Component.literal("Child description");
        }

        @Override
        public boolean shouldRegister() {
            return enabled;
        }

        @Override
        public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
                LiteralArgumentBuilder<FabricClientCommandSource> base
        ) {
            return base.executes(context -> {
                onExecute.run();
                return 1;
            });
        }
    }

    private static final class HiddenChildCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "hidden-child";
        }

        @Override
        public boolean shouldRegister() {
            return false;
        }
    }

    private static final class ChildOfHiddenParentCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "under-hidden";
        }
    }

    private static final class ParentCmd implements RootCommand.Child {
        private final boolean enabled;
        private final List<? extends BazaarUtilsCommand> children;

        private ParentCmd(boolean enabled, List<? extends BazaarUtilsCommand> children) {
            this.enabled = enabled;
            this.children = List.copyOf(children);
        }

        @Override
        public String getCommandName() {
            return "parent";
        }

        @Override
        public List<String> getAliases() {
            return List.of("p");
        }

        @Override
        public Component getDescription() {
            return Component.literal("Parent description");
        }

        @Override
        public boolean shouldRegister() {
            return enabled;
        }

        @Override
        public List<? extends BazaarUtilsCommand> children() {
            return children;
        }
    }

    private static final class HiddenParentCmd implements RootCommand.Child {
        private final List<? extends BazaarUtilsCommand> children;

        private HiddenParentCmd(List<? extends BazaarUtilsCommand> children) {
            this.children = List.copyOf(children);
        }

        @Override
        public String getCommandName() {
            return "hidden-parent";
        }

        @Override
        public boolean shouldRegister() {
            return false;
        }

        @Override
        public List<? extends BazaarUtilsCommand> children() {
            return children;
        }
    }

    private static final class PlainCmd implements RootCommand.Child {
        @Override
        public String getCommandName() {
            return "plain";
        }
    }
}
