package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.generated.BazaarUtilsCommands;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

public interface BazaarUtilsCommand {
    String getCommandName();

    /**
     * Collects every registered {@link BazaarUtilsCommand} whose {@link Command#parent()} is {@code parent},
     * including commands currently gated by {@link #shouldRegister()}.
     * A command with no {@code @Command} annotation is treated as a root command, i.e. it only
     * matches when {@code parent == BazaarUtilsCommand.class}.
     */
    static List<BazaarUtilsCommand> childrenOf(Class<? extends BazaarUtilsCommand> parent) {
        return BazaarUtilsCommands.collected.stream()
                .filter(it -> it instanceof BazaarUtilsCommand)
                .map(it -> (BazaarUtilsCommand) it)
                .filter(it -> {
                    Command ann = it.getClass().getAnnotation(Command.class);

                    return ann == null ? parent == BazaarUtilsCommand.class : ann.parent() == parent;
                })
                .toList();
    }

    /**
     * Whether this command should currently be usable and visible in completions and {@code /bu help}.
     * Gated commands remain mounted in the dispatcher guarded by {@code .requires(...)} so toggling
     * developer mode refreshes availability without a restart.
     */
    default boolean shouldRegister() {
        return true;
    }

    default Component getDescription() {
        return Component.empty();
    }

    default List<String> getAliases() {
        return List.of();
    }

    default List<BazaarUtilsCommand> getSubcommands() {
        return childrenOf(getClass());
    }

    default LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base;
    }

    default List<LiteralArgumentBuilder<FabricClientCommandSource>> getCommandBuilders() {
        List<LiteralArgumentBuilder<FabricClientCommandSource>> builders = new ArrayList<>();
        List<BazaarUtilsCommand> subcommands = getSubcommands();

        builders.add(buildLiteral(getCommandName(), subcommands));

        for (String alias : getAliases()) {
            builders.add(buildLiteral(alias, subcommands));
        }

        return builders;
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> buildLiteral(
            String name,
            List<BazaarUtilsCommand> subcommands
    ) {
        LiteralArgumentBuilder<FabricClientCommandSource> literal = ClientCommands.literal(name);

        subcommands.forEach(subcommand -> subcommand.getCommandBuilders().forEach(literal::then));

        LiteralArgumentBuilder<FabricClientCommandSource> built = getCommandBuilder(literal);
        var customRequirement = built.getRequirement();

        return built.requires(source -> shouldRegister() && customRequirement.test(source));
    }
}
