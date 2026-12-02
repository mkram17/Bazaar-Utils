package com.github.mkram17.bazaarutils.commands.developer;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.DeveloperCommands;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerController;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

@Command(parent = DeveloperCommands.class)
public final class ToggleDeveloperCommand implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "toggle";

    @Getter
    public final Component description = Component.literal("Toggles a BazaarUtils boolean developer utility.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base
                .then(ClientCommands.literal("screen").executes(context -> {
                    PlayerController.runCommand("sbapi toggle screen");
                    return 1;
                }))
                .then(ClientCommands.argument("entry", DevEntryArgument.toggles()).executes(this::execute));
    }

    private int execute(CommandContext<FabricClientCommandSource> context) {
        DebugToggle toggle = context.getArgument("entry", DebugToggle.class);

        toggle.toggle();

        var component = Component.literal("Toggled ")
                .append(Component.literal(toggle.getLocation().toString()).withStyle(ChatFormatting.GOLD))
                .append(toggle.get()
                        ? Component.literal(" on").withStyle(ChatFormatting.GREEN)
                        : Component.literal(" off").withStyle(ChatFormatting.RED));

        PlayerChat.info(component);

        return 1;
    }
}
