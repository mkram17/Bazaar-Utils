package com.github.mkram17.bazaarutils.commands;


import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.util.List;

@Command
public final class RegistryCommands implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "registry";

    @Getter
    public final Component description = Component.literal("Commands to interact with the prices registry.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    @Override
    public List<BazaarUtilsCommand> getSubcommands() {
        return BazaarUtilsCommand.childrenOf(RegistryCommands.class);
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        getSubcommands().forEach(cmd -> cmd.getCommandBuilders().forEach(base::then));

        return base;
    }
}
