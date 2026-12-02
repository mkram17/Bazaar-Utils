package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Module
public final class RootCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "bazaarutils";

    public @NotNull List<BazaarUtilsCommand> getSubcommands() {
        return BazaarUtilsCommand.childrenOf(BazaarUtilsCommand.class);
    }

    private static final List<String> PREFIXES = List.of("bazaarutils", "bu");

    public RootCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                registerWithCommands(dispatcher, getSubcommands())
        );
    }

    private void registerWithCommands(@NotNull CommandDispatcher<FabricClientCommandSource> dispatcher, @NotNull List<BazaarUtilsCommand> subcommands) {
        for (String prefix : PREFIXES) {
            LiteralArgumentBuilder<FabricClientCommandSource> base = getCommandBuilder(ClientCommands.literal(prefix));

            subcommands.forEach(command -> command.getCommandBuilders().forEach(base::then));

            dispatcher.register(base);
        }
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            ConfigUtil.openGUI();

            return 1;
        });
    }
}