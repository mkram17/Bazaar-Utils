package com.github.mkram17.bazaarutils.commands;

import com.google.common.collect.ImmutableListMultimap;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Contract for any {@link Command @Command} subcommand mounted under {@code /bu}.
 *
 * <p>Direct children of {@code /bu} return {@code null} from {@link #parentCommand()};
 * nested commands return their parent command's class.
 */
public interface BazaarUtilsCommand {
    @NotNull String getCommandName();

    default @Nullable Class<? extends BazaarUtilsCommand> parentCommand() {
        Command annotation = getClass().getAnnotation(Command.class);
        if (annotation == null || annotation.parent() == BazaarUtilsCommand.class) {
            return null;
        }
        return annotation.parent();
    }

    /**
     * Whether this command should currently be usable and visible in completions and {@code /bu help}.
     * Gated commands remain mounted in the dispatcher guarded by {@code .requires(...)} so toggling
     * developer mode refreshes availability without a restart.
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

    default @NotNull LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            @NotNull LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base;
    }

    default @NotNull List<LiteralArgumentBuilder<FabricClientCommandSource>> getCommandBuilders(
            @NotNull ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> childrenByParent
    ) {
        List<LiteralArgumentBuilder<FabricClientCommandSource>> builders = new ArrayList<>();
        List<BazaarUtilsCommand> subcommands = childrenByParent.get(getClass());

        builders.add(buildLiteral(getCommandName(), subcommands, childrenByParent));

        for (String alias : getAliases()) {
            builders.add(buildLiteral(alias, subcommands, childrenByParent));
        }

        return builders;
    }

    private @NotNull LiteralArgumentBuilder<FabricClientCommandSource> buildLiteral(
            @NotNull String name,
            @NotNull List<BazaarUtilsCommand> subcommands,
            @NotNull ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> childrenByParent
    ) {
        LiteralArgumentBuilder<FabricClientCommandSource> literal = ClientCommands.literal(name);

        for (BazaarUtilsCommand subcommand : subcommands) {
            subcommand.getCommandBuilders(childrenByParent).forEach(literal::then);
        }

        LiteralArgumentBuilder<FabricClientCommandSource> built = getCommandBuilder(literal);
        var customRequirement = built.getRequirement();

        return built.requires(source -> shouldRegister() && customRequirement.test(source));
    }

    static @NotNull List<BazaarUtilsCommand> topLevel(@NotNull List<BazaarUtilsCommand> allCommands) {
        return allCommands.stream()
                .filter(command -> command.parentCommand() == null)
                .toList();
    }

    static @NotNull ImmutableListMultimap<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> indexChildren(
            @NotNull List<BazaarUtilsCommand> allCommands
    ) {
        ImmutableListMultimap.Builder<Class<? extends BazaarUtilsCommand>, BazaarUtilsCommand> builder =
                ImmutableListMultimap.builder();
        for (BazaarUtilsCommand command : allCommands) {
            Class<? extends BazaarUtilsCommand> parent = command.parentCommand();
            if (parent != null) {
                builder.put(parent, command);
            }
        }
        return builder.build();
    }
}
