package com.github.mkram17.bazaarutils.commands.general;

import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import org.jspecify.annotations.NullMarked;

/** Client command ({@code /bu update [check|install|status]}) backed by {@link UpdateManager}. */
@NullMarked
@RootCommand.Subcommand
public final class UpdateCommand implements RootCommand.Child {
    @Getter
    public final String commandName = "update";

    @Getter
    public final Component description = Component.literal("Checks for, inspects, or installs Bazaar Utils updates.")
            .withStyle(ChatFormatting.GRAY);

    private final UpdateManager updateManager;

    public UpdateCommand(UpdateManager updateManager) {
        this.updateManager = updateManager;
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        return base
                .executes(context -> runCheck())
                .then(ClientCommands.literal("check").executes(context -> runCheck()))
                .then(ClientCommands.literal("install").executes(context -> runInstall()))
                .then(ClientCommands.literal("status").executes(context -> runStatus()));
    }

    private int runCheck() {
        PlayerChat.info("Checking for Bazaar Utils updates...");

        updateManager.checkForUpdates(true, false);

        return 1;
    }

    private int runInstall() {
        PlayerChat.info("Checking and preparing update...");

        updateManager.installAvailableUpdate();

        return 1;
    }

    private int runStatus() {
        VersionSupport.Installation install = updateManager.installation();
        UpdateManager.State state = updateManager.state();

        MutableComponent message = Component.literal(
                "Installed: " + install.modVersion().getFriendlyString()
                        + " (MC " + install.minecraftVersion().getFriendlyString() + ")"
                        + "\nChannel: " + updateManager.effectiveChannel()
                        + " (configured: " + updateManager.configuredChannel() + ")"
                        + "\nOrigin: " + install.originKind()
                        + " (auto-installable: " + install.isInstallable() + ")"
                        + "\nState: " + state.describe()
        ).withStyle(ChatFormatting.GRAY);

        UpdateRelease activeRelease = switch (state) {
            case UpdateManager.State.Available available -> available.release();
            case UpdateManager.State.Staged staged -> staged.release();
            default -> null;
        };
        if (activeRelease != null) {
            message.append(Component.literal(" "));
            message.append(UpdateManager.openLinkButton(activeRelease.source(), activeRelease.pageUrl()));
        }

        PlayerChat.info(message);

        return 1;
    }
}
