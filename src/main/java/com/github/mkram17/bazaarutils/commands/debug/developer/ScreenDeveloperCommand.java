package com.github.mkram17.bazaarutils.commands.debug.developer;

import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
@DeveloperCommands.Subcommand
public final class ScreenDeveloperCommand implements DeveloperCommands.Child {

    @Getter
    public final String commandName = "screen";

    @Getter
    public final Component description = Component.literal("Opens the SkyBlockAPI developer toggles screen.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            PlayerController.runCommand("sbapi toggle screen");

            return 1;
        });
    }
}
