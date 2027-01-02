package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.NullMarked;

import java.util.List;

/** Lists all registered {@code /bu} commands. */
@NullMarked
@RootCommand.Subcommand
public final class HelpCommand implements RootCommand.Child {
    private static final String COMMAND_NAME = "help";

    private static final Component DESCRIPTION = Component.literal("Lists all available commands.").withStyle(ChatFormatting.GRAY);

    private final List<RootCommand.Child> topLevelCommands;

    public HelpCommand(List<RootCommand.Child> commands) {
        this.topLevelCommands = List.copyOf(commands);
    }

    public List<BazaarUtilsCommand> commands() {
        return BazaarUtilsCommand.flatten(topLevelCommands);
    }

    @Override
    public String getCommandName() {
        return COMMAND_NAME;
    }

    @Override
    public Component getDescription() {
        return DESCRIPTION;
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base.executes(this::execute);
    }

    private int execute(CommandContext<FabricClientCommandSource> context) {
        MutableComponent message = Component.literal("BazaarUtils Commands\n").withStyle(ChatFormatting.GOLD);

        message.append(Component.literal("---------------------\n").withStyle(ChatFormatting.DARK_GRAY));
        message.append(Component.literal("/bu " + COMMAND_NAME).withStyle(ChatFormatting.GREEN));
        message.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY));
        message.append(DESCRIPTION);
        message.append(Component.literal("\n"));

        for (BazaarUtilsCommand command : topLevelCommands) {
            if (!command.shouldRegister()) continue;

            appendCommand(message, command, "/bu");
        }

        message.append(Component.literal("---------------------").withStyle(ChatFormatting.DARK_GRAY));

        PlayerChat.info(message);

        return 1;
    }

    private void appendCommand(MutableComponent message, BazaarUtilsCommand command, String path) {
        String fullPath = path + " " + command.getCommandName();

        message.append(Component.literal(fullPath).withStyle(ChatFormatting.GREEN));
        message.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY));
        message.append(command.getDescription());
        message.append(Component.literal("\n"));

        for (BazaarUtilsCommand subcommand : command.children()) {
            if (!subcommand.shouldRegister()) continue;

            appendCommand(message, subcommand, fullPath);
        }
    }
}
