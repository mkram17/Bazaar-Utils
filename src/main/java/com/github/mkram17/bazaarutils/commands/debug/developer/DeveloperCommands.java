package com.github.mkram17.bazaarutils.commands.debug.developer;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.List;

@NullMarked
@RootCommand.Subcommand
public final class DeveloperCommands implements RootCommand.Child {
    private final List<Child> subcommands;

    public DeveloperCommands(List<Child> subcommands) {
        this.subcommands = List.copyOf(subcommands);
    }

    @Override
    public List<? extends BazaarUtilsCommand> children() {
        return subcommands;
    }


    @Getter
    public final String commandName = "developer";

    @Getter
    public final Component description = Component.literal("Toggles developer mode.").withStyle(ChatFormatting.GRAY);

    @Getter
    public final List<String> aliases = List.of("dev");

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(this::toggleDeveloperMode);
    }

    private int toggleDeveloperMode(CommandContext<FabricClientCommandSource> context) {
        boolean next = !BUConfig.DEVELOPER_MODE_TOGGLE.get();
        BUConfig.DEVELOPER_MODE_TOGGLE.accept(next);

        ConfigUtil.scheduleConfigSave();

        PlayerChat.info(next ? "Developer mode enabled." : "Developer mode disabled.");

        return 1;
    }

    public static boolean isEnabled() {
        return BUConfig.DEVELOPER_MODE_TOGGLE.get();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Subcommand mounted under {@link DeveloperCommands}. */
    public interface Child extends BazaarUtilsCommand {}

    /** Registers a {@link Child} subcommand under {@link DeveloperCommands}. */
    @BazaarUtilsBinding(contract = Child.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    public @interface Subcommand {
        int priority() default 0;
    }
}
