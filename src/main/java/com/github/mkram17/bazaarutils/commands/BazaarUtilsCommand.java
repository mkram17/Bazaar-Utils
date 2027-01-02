package com.github.mkram17.bazaarutils.commands;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;

/**
 * Contract for any command node mounted in the {@code /bu} command tree.
 *
 * <p>Top-level commands implement {@link RootCommand.Child} and are registered via
 * {@link RootCommand.Subcommand @RootCommand.Subcommand}; nested subcommands implement
 * their parent group's {@code Child} subinterface and nested {@code @Subcommand} binding.
 */
@NullMarked
public interface BazaarUtilsCommand {
    String getCommandName();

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

    /** Direct child subcommands mounted under this command node. */
    default List<? extends BazaarUtilsCommand> children() {
        return List.of();
    }

    default LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base;
    }

    default List<LiteralArgumentBuilder<FabricClientCommandSource>> getCommandBuilders() {
        List<LiteralArgumentBuilder<FabricClientCommandSource>> builders = new ArrayList<>();
        builders.add(buildLiteral(getCommandName()));

        for (String alias : getAliases()) {
            builders.add(buildLiteral(alias));
        }

        return builders;
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> buildLiteral(String name) {
        LiteralArgumentBuilder<FabricClientCommandSource> literal = ClientCommands.literal(name);

        for (BazaarUtilsCommand subcommand : children()) {
            subcommand.getCommandBuilders().forEach(literal::then);
        }

        LiteralArgumentBuilder<FabricClientCommandSource> built = getCommandBuilder(literal);
        var requirement = built.getRequirement();

        return built.requires(source -> shouldRegister() && requirement.test(source));
    }

    /** Depth-first flattening of {@code roots} and all transitive {@link #children()}. */
    static List<BazaarUtilsCommand> flatten(List<? extends BazaarUtilsCommand> roots) {
        List<BazaarUtilsCommand> all = new ArrayList<>();
        for (BazaarUtilsCommand root : roots) {
            collect(root, all);
        }

        return List.copyOf(all);
    }

    private static void collect(BazaarUtilsCommand command, List<BazaarUtilsCommand> out) {
        out.add(command);
        for (BazaarUtilsCommand child : command.children()) {
            collect(child, out);
        }
    }
}
