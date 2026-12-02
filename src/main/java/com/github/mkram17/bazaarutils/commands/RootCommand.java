package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;

import java.util.List;

@Module
public final class RootCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "bazaarutils";

    @Getter
    public final List<String> aliases = List.of("bu");

    @Override
    public List<BazaarUtilsCommand> getSubcommands() {
        return BazaarUtilsCommand.childrenOf(BazaarUtilsCommand.class);
    }

    public RootCommand() {
        BUConfig.DEVELOPER_MODE_TOGGLE.addListener((previous, next) -> refreshCommands());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                getCommandBuilders().forEach(dispatcher::register)
        );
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

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            ConfigUtil.openGUI();

            return 1;
        });
    }
}
