package com.github.mkram17.bazaarutils.commands.deprecated;

import com.github.mkram17.bazaarutils.commands.BazaarUtilsCommand;
import com.github.mkram17.bazaarutils.commands.Command;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jspecify.annotations.NullMarked;

@Command
@Deprecated
@NullMarked
public final class DeprecatedSellRestrictionsCommand implements BazaarUtilsCommand {

    @Getter
    public final String commandName = "sellrestrictions";

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        return base.executes(context -> {
            PlayerChat.info("""
                This command has been deprecated as of version 1.0.0.
                
                To access the system replacing this feature, take a look at the "Instant Sell Rules" category in the "Inventory" Mod Config.
                """
            );

            return 1;
        });
    }
}
