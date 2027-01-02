package com.github.mkram17.bazaarutils.commands;

import lombok.Getter;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

@NullMarked
@Command
public final class RegistryCommands implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "registry";

    @Getter
    public final Component description = Component.literal("Commands to interact with the prices registry.").withStyle(ChatFormatting.GRAY);

    @Override
    public boolean shouldRegister() {
        return DeveloperCommands.isEnabled();
    }
}
