package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.google.common.collect.ImmutableListMultimap;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Root {@code /bazaarutils} ({@code /bu}) command mounting every injected {@link BazaarUtilsCommand}. */
@BazaarUtilsModule
public final class RootCommand implements OnModuleInit {
    private static final String COMMAND_NAME = "bazaarutils";
    private static final List<String> ALIASES = List.of("bu");

    private final List<BazaarUtilsCommand> topLevelCommands;
    private final ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> childrenByParent;

    public RootCommand(@NotNull List<BazaarUtilsCommand> commands) {
        this.topLevelCommands = BazaarUtilsCommand.topLevel(commands);
        this.childrenByParent = BazaarUtilsCommand.indexChildren(commands);
    }

    public @NotNull List<BazaarUtilsCommand> commands() {
        List<BazaarUtilsCommand> all = new ArrayList<>(topLevelCommands.size() + childrenByParent.size());
        all.addAll(topLevelCommands);
        all.addAll(childrenByParent.values());
        return List.copyOf(all);
    }

    @Override
    public void onModuleInit() {
        BUConfig.DEVELOPER_MODE_TOGGLE.addListener((previous, next) -> refreshCommands());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(buildRootLiteral(COMMAND_NAME));
            for (String alias : ALIASES) {
                dispatcher.register(buildRootLiteral(alias));
            }
        });
    }

    @NotNull LiteralArgumentBuilder<FabricClientCommandSource> buildRootLiteral(@NotNull String name) {
        LiteralArgumentBuilder<FabricClientCommandSource> literal = ClientCommands.literal(name);

        for (BazaarUtilsCommand command : topLevelCommands) {
            command.getCommandBuilders(childrenByParent).forEach(literal::then);
        }

        return literal.executes(context -> {
            ConfigUtil.openGUI();
            return 1;
        });
    }

    public static void refreshCommands() {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;

        client.execute(() -> {
            if (client.getConnection() == null) return;

            try {
                ClientCommands.refreshCommandCompletions();
            } catch (IllegalStateException ignored) {
                // Commands packet has not arrived yet; completions will update once it does.
            }
        });
    }
}
