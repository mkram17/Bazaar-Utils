package com.github.mkram17.bazaarutils.commands.general;

import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversionsUpdater;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
@RootCommand.Subcommand
public final class UpdateResourcesCommand implements RootCommand.Child {

    @Getter
    public final String commandName = "updateresources";

    @Getter
    public final Component description = Component.literal("Checks for and applies resource updates.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            PlayerChat.info("Checking for resource updates...");

            BazaarConversionsUpdater.checkForUpdates(true);

            return 1;
        });
    }
}
