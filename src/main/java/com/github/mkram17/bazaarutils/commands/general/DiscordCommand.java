package com.github.mkram17.bazaarutils.commands.general;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.jspecify.annotations.NullMarked;

@NullMarked
@RootCommand.Subcommand
public final class DiscordCommand implements RootCommand.Child {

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

                client.gui.setScreen(null);
            }, BazaarUtils.DISCORD_LINK, true)));

            return 1;
        });
    }
}
