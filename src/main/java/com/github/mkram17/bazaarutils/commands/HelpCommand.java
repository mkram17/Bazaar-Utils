package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.generated.BazaarUtilsModules;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

@Command
public final class HelpCommand implements BazaarUtilsCommand {

    @Getter public final String commandName = "help";
    @Getter public final Component description = Component.literal("Lists all available commands.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(this::execute);
    }

    private int execute(@NotNull CommandContext<FabricClientCommandSource> context) {
        RootCommand root = BazaarUtilsModules.RootCommand;

        MutableComponent message = Component.literal("BazaarUtils Commands\n").withStyle(ChatFormatting.GOLD);

        message.append(Component.literal("---------------------\n").withStyle(ChatFormatting.DARK_GRAY));
        for (BazaarUtilsCommand command : root.getSubcommands()) {
            if (!command.shouldRegister()) continue;

            appendCommand(message, command, "/bu");
        }
        message.append(Component.literal("---------------------").withStyle(ChatFormatting.DARK_GRAY));

        PlayerChat.info(message);

        return 1;
    }

    private void appendCommand(@NotNull MutableComponent message, @NotNull BazaarUtilsCommand command, @NotNull String path) {
        String fullPath = path + " " + command.getCommandName();

        message.append(Component.literal(fullPath).withStyle(ChatFormatting.GREEN));
        message.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY));
        message.append(command.getDescription());
        message.append(Component.literal("\n"));

        for (BazaarUtilsCommand sub : command.getSubcommands()) {
            if (!sub.shouldRegister()) continue;

            appendCommand(message, sub, fullPath);
        }
    }
}
