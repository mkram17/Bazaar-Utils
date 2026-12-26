package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.patcher.ConfigPatches;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.google.common.collect.ImmutableListMultimap;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
    @DisplayName("@Command metadata & indexing")
    class MetadataAndIndexing {
        @Test
        void commandAnnotationUsesRuntimeRetention() {
            Retention retention = Command.class.getAnnotation(Retention.class);
            assertNotNull(retention);
            assertEquals(RetentionPolicy.RUNTIME, retention.value());
        }

        @Test
        void separatesTopLevelAndNestedCommandsViaRuntimeAnnotation() {
            ParentCmd parent = new ParentCmd(true);
            ChildCmd child = new ChildCmd(true, true);
            UnannotatedCmd plain = new UnannotatedCmd();

            List<BazaarUtilsCommand> all = List.of(parent, child, plain);
            assertEquals(List.of(parent, plain), BazaarUtilsCommand.topLevel(all));
            assertNull(parent.parentCommand());
            assertNull(plain.parentCommand());
            assertEquals(ParentCmd.class, child.parentCommand());

            ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> children =
                    BazaarUtilsCommand.indexChildren(all);
            assertEquals(List.of(child), children.get(ParentCmd.class));
            assertTrue(children.get(ChildCmd.class).isEmpty());
        }
    }

    @Nested
    @DisplayName("Brigadier mounting, aliases & gating")
    class BrigadierMountingAndGating {
        @Test
        void mountsAliasesAndNestedChildrenInBrigadierDispatcher() throws CommandSyntaxException {
            AtomicBoolean childExecuted = new AtomicBoolean(false);
            ParentCmd parent = new ParentCmd(true);
            ChildCmd child = new ChildCmd(true, true, () -> childExecuted.set(true));

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            var children = BazaarUtilsCommand.indexChildren(List.of(parent, child));
            parent.getCommandBuilders(children).forEach(dispatcher::register);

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

            BazaarUtilsCommand gated = new BazaarUtilsCommand() {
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
            gated.getCommandBuilders(ImmutableListMultimap.of()).forEach(dispatcher::register);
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
    }

    @Nested
    @DisplayName("HelpCommand & RootCommand")
    class HelpAndRootCommands {
        @Test
        void helpCommandListsRegisteredCommandsAndSkipsGatedSubtrees() throws CommandSyntaxException {
            ParentCmd visibleParent = new ParentCmd(true);
            ChildCmd visibleChild = new ChildCmd(true, true);
            HiddenChildCmd hiddenChild = new HiddenChildCmd();
            HiddenParentCmd hiddenParent = new HiddenParentCmd();
            ChildOfHiddenParentCmd orphanedChild = new ChildOfHiddenParentCmd();

            HelpCommand help = new HelpCommand(List.of(
                    visibleParent, visibleChild, hiddenChild, hiddenParent, orphanedChild));

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            help.getCommandBuilders(ImmutableListMultimap.of()).forEach(dispatcher::register);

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
        void rootCommandOpensConfigGuiForPrimaryAndAliasNames() throws Exception {
            RootCommand root = new RootCommand(List.of(new ParentCmd(true)));
            Method buildRootLiteral = RootCommand.class.getDeclaredMethod("buildRootLiteral", String.class);
            buildRootLiteral.setAccessible(true);

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            @SuppressWarnings("unchecked")
            LiteralArgumentBuilder<FabricClientCommandSource> primary =
                    (LiteralArgumentBuilder<FabricClientCommandSource>) buildRootLiteral.invoke(root, "bazaarutils");
            @SuppressWarnings("unchecked")
            LiteralArgumentBuilder<FabricClientCommandSource> alias =
                    (LiteralArgumentBuilder<FabricClientCommandSource>) buildRootLiteral.invoke(root, "bu");
            dispatcher.register(primary);
            dispatcher.register(alias);

            FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);
            try (MockedStatic<ConfigPatches> patches = Mockito.mockStatic(ConfigPatches.class);
                 MockedStatic<ConfigUtil> configUtil = Mockito.mockStatic(ConfigUtil.class)) {
                patches.when(ConfigPatches::loadPatches).thenReturn(Map.of());
                assertEquals(1, dispatcher.execute("bazaarutils", source));
                assertEquals(1, dispatcher.execute("bu", source));
                configUtil.verify(ConfigUtil::openGUI, Mockito.times(2));
            }
        }

        @Test
        void refreshCommandsGuardsNullClientNullConnectionAndIllegalState() {
            try (MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
                 MockedStatic<ClientCommands> clientCommandsMock = Mockito.mockStatic(ClientCommands.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraftMock.when(Minecraft::getInstance).thenReturn(null);
                RootCommand.refreshCommands();
                clientCommandsMock.verifyNoInteractions();

                Minecraft client = Mockito.mock(Minecraft.class);
                Mockito.doAnswer(invocation -> {
                    invocation.getArgument(0, Runnable.class).run();
                    return null;
                }).when(client).execute(Mockito.any(Runnable.class));
                Mockito.when(client.getConnection()).thenReturn(null);
                minecraftMock.when(Minecraft::getInstance).thenReturn(client);

                RootCommand.refreshCommands();
                clientCommandsMock.verifyNoInteractions();

                ClientPacketListener connection = Mockito.mock(ClientPacketListener.class);
                Mockito.when(client.getConnection()).thenReturn(connection);
                clientCommandsMock.when(ClientCommands::refreshCommandCompletions)
                        .thenThrow(new IllegalStateException("commands packet not arrived"));
                RootCommand.refreshCommands();
                clientCommandsMock.verify(ClientCommands::refreshCommandCompletions);
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    @Command(parent = ParentCmd.class)
    private static class ChildCmd implements BazaarUtilsCommand {
        private final boolean enabled;
        private final boolean aliasEnabled;
        private final Runnable onExecute;

        private ChildCmd(boolean enabled, boolean aliasEnabled) {
            this(enabled, aliasEnabled, () -> {});
        }

        private ChildCmd(boolean enabled, boolean aliasEnabled, Runnable onExecute) {
            this.enabled = enabled;
            this.aliasEnabled = aliasEnabled;
            this.onExecute = onExecute;
        }

        @Override
        public String getCommandName() {
            return "child";
        }

        @Override
        public List<String> getAliases() {
            return aliasEnabled ? List.of("c") : List.of();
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

    @Command(parent = ParentCmd.class)
    private static class HiddenChildCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "hidden-child";
        }

        @Override
        public boolean shouldRegister() {
            return false;
        }
    }

    @Command(parent = HiddenParentCmd.class)
    private static class ChildOfHiddenParentCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "under-hidden";
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    @Command
    private static class ParentCmd implements BazaarUtilsCommand {
        private final boolean enabled;

        private ParentCmd(boolean enabled) {
            this.enabled = enabled;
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
    }

    @Command
    private static class HiddenParentCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "hidden-parent";
        }

        @Override
        public boolean shouldRegister() {
            return false;
        }
    }

    private static class UnannotatedCmd implements BazaarUtilsCommand {
        @Override
        public String getCommandName() {
            return "plain";
        }
    }
}
