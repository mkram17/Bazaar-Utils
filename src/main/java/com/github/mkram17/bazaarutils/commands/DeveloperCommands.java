package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.List;

@Command
public final class DeveloperCommands implements BazaarUtilsCommand {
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

    private int toggleDeveloperMode(@NotNull CommandContext<FabricClientCommandSource> context) {
        boolean next = !BUConfig.DEVELOPER_MODE_TOGGLE.get();
        BUConfig.DEVELOPER_MODE_TOGGLE.accept(next);

        ConfigUtil.scheduleConfigSave();

        PlayerChat.info(next ? "Developer mode enabled." : "Developer mode disabled.");

        return 1;
    }

    public static boolean isEnabled() {
        return BUConfig.DEVELOPER_MODE_TOGGLE.get();
    }
}
