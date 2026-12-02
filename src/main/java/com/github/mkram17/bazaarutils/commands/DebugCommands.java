package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.utils.dev.dumps.CapturedDumpStore;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsDebugDumps;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import tech.thatgravyboat.skyblockapi.helpers.McClient;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Command
public final class DebugCommands implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "debug";

    @Getter
    public final Component description = Component.literal("Prints diagnostic snapshots for support triage.").withStyle(ChatFormatting.GRAY);

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(LiteralArgumentBuilder<FabricClientCommandSource> base) {
        List<DebugDumpProvider> providers = BazaarUtilsDebugDumps.collected.stream()
                .filter(DebugDumpProvider.class::isInstance)
                .map(DebugDumpProvider.class::cast)
                .toList();

        base.executes(ctx -> {
            List<DebugDumpBuilder.RootDump> bundled = providers.stream()
                    .filter(DebugDumpProvider::includeInBundle)
                    .sorted(Comparator.comparingInt(DebugDumpProvider::bundleOrder)
                            .thenComparing(DebugDumpProvider::topic))
                    .map(DebugDumpProvider::build)
                    .toList();

            DebugDumpBuilder.bundle("Bazaar Utils - Debug Bundle", bundled).send();

            return 1;
        });

        Map<String, LiteralArgumentBuilder<FabricClientCommandSource>> groups = new LinkedHashMap<>();
        for (DebugDumpProvider provider : providers) {
            String debugTopic = provider.topic();

            int colonIndex = debugTopic.indexOf(':');

            if (colonIndex > 0 && colonIndex < debugTopic.length() - 1) {
                String prefix = debugTopic.substring(0, colonIndex);
                String subtopic = debugTopic.substring(colonIndex + 1);

                LiteralArgumentBuilder<FabricClientCommandSource> group = groups.computeIfAbsent(prefix, ClientCommands::literal);
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(subtopic);

                provider.configureCommand(child);
                group.then(child);

                if (provider.isGroupDefault()) {
                    group.executes(context -> {
                        provider.build().send();

                        return 1;
                    });
                }
            } else {
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(debugTopic);

                provider.configureCommand(child);
                base.then(child);
            }
        }

        groups.values().forEach(base::then);

        base.then(ClientCommands.literal("copy")
                .then(ClientCommands.argument("id", StringArgumentType.word())
                        .executes(ctx -> {
                            String id = StringArgumentType.getString(ctx, "id");
                            CapturedDumpStore.get(id).ifPresentOrElse(
                                    dump -> {
                                        McClient.INSTANCE.setClipboard(dump);

                                        PlayerChat.info("Copied error report #" + id + " to clipboard.");
                                    },
                                    () -> PlayerChat.warn("Error report #" + id + " is no longer available in memory.")
                            );
                            return 1;
                        })));

        return base;
    }
}
