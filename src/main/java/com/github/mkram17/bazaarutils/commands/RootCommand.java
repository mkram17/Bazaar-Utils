package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

/** Root {@code /bazaarutils} ({@code /bu}) command mounting every injected {@link Child}. */
@NullMarked
@BazaarUtilsModule
public final class RootCommand implements OnModuleInit {
    private static final String COMMAND_NAME = "bazaarutils";
    private static final List<String> ALIASES = List.of("bu");

    private final List<Child> topLevelCommands;

    public RootCommand(List<Child> commands) {
        this.topLevelCommands = List.copyOf(commands);
    }

    public List<BazaarUtilsCommand> commands() {
        return BazaarUtilsCommand.flatten(topLevelCommands);
    }

    @Override
    public void onModuleInit() {
        BUConfig.DEVELOPER_MODE_TOGGLE.addListener((previous, next) -> refreshCommands());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(buildRootLiteral(COMMAND_NAME));
            for (String alias : ALIASES) {
                dispatcher.register(buildRootLiteral(alias));
            }
        });
    }

    LiteralArgumentBuilder<FabricClientCommandSource> buildRootLiteral(String name) {
        LiteralArgumentBuilder<FabricClientCommandSource> literal = ClientCommands.literal(name);

        for (Child command : topLevelCommands) {
            command.getCommandBuilders().forEach(literal::then);
        }

        return literal.executes(context -> {
            ConfigUtil.openGUI();

            return 1;
        });
    }

    public static void refreshCommands() {
        Minecraft client = Minecraft.getInstance();

        client.execute(() -> {
            if (client.getConnection() == null) return;

            try {
                ClientCommands.refreshCommandCompletions();
            } catch (IllegalStateException ignored) {
                // Commands packet has not arrived yet; completions will update once it does.
            }
        });
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Top-level command mounted directly under {@code /bu}. */
    public interface Child extends BazaarUtilsCommand {}

    /** Registers a top-level {@link Child} command with {@link RootCommand} and {@link HelpCommand}. */
    @BazaarUtilsBinding(contract = Child.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    public @interface Subcommand {
        int priority() default 0;
    }
}
