package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.common.collect.ImmutableListMultimap;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/** Lists all registered {@code /bu} commands. */
@Command
public final class HelpCommand implements BazaarUtilsCommand {
    private static final String COMMAND_NAME = "help";
    private static final Component DESCRIPTION = Component.literal("Lists all available commands.").withStyle(ChatFormatting.GRAY);

    private final List<BazaarUtilsCommand> topLevelCommands;
    private final ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> childrenByParent;

    public HelpCommand(@NotNull List<BazaarUtilsCommand> commands) {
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
    public @NotNull String getCommandName() {
        return COMMAND_NAME;
    }

    @Override
    public @NotNull Component getDescription() {
        return DESCRIPTION;
    }

    @Override
    public @NotNull LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            @NotNull LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base.executes(this::execute);
    }

    private int execute(@NotNull CommandContext<FabricClientCommandSource> context) {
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

    private void appendCommand(@NotNull MutableComponent message, @NotNull BazaarUtilsCommand command, @NotNull String path) {
        String fullPath = path + " " + command.getCommandName();

        message.append(Component.literal(fullPath).withStyle(ChatFormatting.GREEN));
        message.append(Component.literal(" - ").withStyle(ChatFormatting.DARK_GRAY));
        message.append(command.getDescription());
        message.append(Component.literal("\n"));

        for (BazaarUtilsCommand subcommand : childrenByParent.get(command.getClass())) {
            if (!subcommand.shouldRegister()) continue;

            appendCommand(message, subcommand, fullPath);
        }
    }
}
