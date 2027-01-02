package com.github.mkram17.bazaarutils.commands.activity;

import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
@ActivityCommands.Subcommand
public final class ClearActivityCommand implements ActivityCommands.Child {
    @Getter
    public final String commandName = "clear";

    @Getter
    public final Component description = Component.literal("Clears all stored activity records for the active profile.")
            .withStyle(ChatFormatting.RED);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base.executes(context -> {
            ProfileKey profileKey = ProfileKey.current().orElse(null);
            if (profileKey == null) {
                PlayerChat.warn("No active SkyBlock profile detected.");

                return 0;
            }

            int cleared = BazaarActivityStorage.clear(profileKey);
            PlayerChat.info(Component.literal("Cleared %d activity record(s) for %s."
                    .formatted(cleared, profileKey.profileName())).withStyle(ChatFormatting.RED));

            return 1;
        });
    }
}
