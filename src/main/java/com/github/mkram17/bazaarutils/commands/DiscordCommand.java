package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.ChatFormatting;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.util.Util;

@Command
public final class DiscordCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "discord";

    @Getter
    public final Component description = Component.literal("Opens the BazaarUtils Discord invite.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            Minecraft client = Minecraft.getInstance();

            client.schedule(() -> client.gui.setScreen(new ConfirmLinkScreen(confirmed -> {
                if (confirmed) {
                    Util.getPlatform().openUri(PlayerChat.DISCORD_URI);
                }

                Minecraft.getInstance().gui.setScreen(null);
            }, BazaarUtils.DISCORD_LINK, true)));

            return 1;
        });
    }
}