package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.generated.BazaarUtilsCommands;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

public interface BazaarUtilsCommand {
    String getCommandName();

    /**
     * Collects every registered {@link BazaarUtilsCommand} whose {@link Command#parent()} is {@code parent}.
     * A command with no {@code @Command} annotation is treated as a root command, i.e. it only
     * matches when {@code parent == BazaarUtilsCommand.class}. Commands that opt out via
     * {@link #shouldRegister()} are excluded.
     */
    static @NotNull List<BazaarUtilsCommand> childrenOf(@NotNull Class<? extends BazaarUtilsCommand> parent) {
        return BazaarUtilsCommands.collected.stream()
                .filter(it -> it instanceof BazaarUtilsCommand)
                .map(it -> (BazaarUtilsCommand) it)
                .filter(it -> {
                    Command ann = it.getClass().getAnnotation(Command.class);

                    return ann == null ? parent == BazaarUtilsCommand.class : ann.parent() == parent;
                })
                .filter(BazaarUtilsCommand::shouldRegister)
                .toList();
    }

    /**
     * Whether this command should be attached to the dispatcher at all. Commands gated behind a
     * toggle return {@code false} to stay absent from both the command tree and {@code /bu help},
     * along with their whole subtree.
     */
    default boolean shouldRegister() {
        return true;
    }

    default @NotNull Component getDescription() {
        return Component.empty();
    }

    default @NotNull List<String> getAliases() {
        return List.of();
    }

    default @NotNull List<BazaarUtilsCommand> getSubcommands() { return List.of(); }

    LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(@NotNull LiteralArgumentBuilder<FabricClientCommandSource> base);

    default @NotNull List<LiteralArgumentBuilder<FabricClientCommandSource>> getCommandBuilders() {
        List<LiteralArgumentBuilder<FabricClientCommandSource>> builders = new ArrayList<>();

        builders.add(getCommandBuilder(ClientCommands.literal(getCommandName())));

        for (String alias : getAliases()) {
            builders.add(getCommandBuilder(ClientCommands.literal(alias)));
        }

        return builders;
    }
}