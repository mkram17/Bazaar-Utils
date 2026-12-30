package com.github.mkram17.bazaarutils.features.chat;

import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientJoin;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
@BazaarUtilsModule
public final class JoinMessages implements OnClientJoin {

    private static final Component WELCOME_MESSAGE = Component.literal("Thanks for installing! Use /bu or /bazaarutils help to configure the mod.").withStyle(ChatFormatting.GREEN);

    private static final Component DISCORD_MESSAGE = Component.literal("For more help or to report a bug, join the ")
            .withStyle(ChatFormatting.GREEN)
            .append(PlayerChat.DISCORD_TEXT)
            .append(Component.literal("!").withStyle(ChatFormatting.GREEN));

    @Override
    public void onClientJoin(Minecraft client) {
        if (MetadataConfig.IS_FIRST_LOAD) {
            sendFirstLoadMessages();
        } else if (MetadataConfig.SIGNIFICANT_VERSION_UPGRADE) {
            sendSignificantUpdateMessages();
        }
    }

    private void sendFirstLoadMessages() {
        TickScheduler.schedule(40, () -> PlayerChat.info(WELCOME_MESSAGE));
        TickScheduler.schedule(100, () -> PlayerChat.info(DISCORD_MESSAGE));

        MetadataConfig.IS_FIRST_LOAD = false;
        BazaarUtilsConfig.scheduleSave();
    }

    private void sendSignificantUpdateMessages() {
        Component updateMessage = Component.literal(MetadataConfig.UPDATE_NOTES).withStyle(ChatFormatting.DARK_GREEN);
        TickScheduler.schedule(40, () -> PlayerChat.info(updateMessage));
        TickScheduler.schedule(41, () -> PlayerChat.info(PlayerChat.CHANGELOG_TEXT));

        MetadataConfig.SIGNIFICANT_VERSION_UPGRADE = false;
        BazaarUtilsConfig.scheduleSave();
    }
}
