package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.features.dev.DebugDumps;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Command;
import com.github.mkram17.bazaarutils.utils.dumps.CapturedDump;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.DumpClipboard;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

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
        base.executes(context -> {
            List<DebugDumpBuilder.RootDump> bundled = DebugDumps.bundled().stream()
                    .map(DebugDumpProvider::build)
                    .toList();

            DebugDumpBuilder.bundle("Bazaar Utils - Debug Bundle", bundled).withSourceKey("bundle").send();

            return 1;
        });

        Map<String, LiteralArgumentBuilder<FabricClientCommandSource>> groups = new LinkedHashMap<>();
        for (DebugDumpProvider provider : DebugDumps.all()) {
            DebugDumpTopic topic = provider.topic();

            if (topic.isGrouped()) {
                LiteralArgumentBuilder<FabricClientCommandSource> group = groups.computeIfAbsent(topic.group(), ClientCommands::literal);
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(topic.leaf());

                provider.configureCommand(child);
                group.then(child);

                if (provider.isGroupDefault()) {
                    group.executes(context -> {
                        provider.build().send();
                        return 1;
                    });
                }
            } else {
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(topic.leaf());
                provider.configureCommand(child);
                base.then(child);
            }
        }

        groups.values().forEach(base::then);

        base.then(ClientCommands.literal("copy")
                .executes(context -> {
                    DebugDumps.latestCapturedDump().ifPresentOrElse(
                            DebugCommands::copyCapturedDump,
                            () -> PlayerChat.warn("No captured dumps available yet.")
                    );
                    return 1;
                })
                .then(ClientCommands.argument("id", StringArgumentType.word())
                        .suggests(IterableSuggestionProvider.of(
                                DebugDumps::recentCapturedDumps,
                                CapturedDump::id,
                                entry -> entry.kind().label() + " " + entry.sourceKey() + " " + entry.summary(),
                                entry -> {
                                    String age = TimeUtil.formatAge(System.currentTimeMillis(), entry.capturedAtMs());

                                    ChatFormatting color = entry.kind() == CapturedDump.Kind.ERROR
                                            ? ChatFormatting.RED
                                            : ChatFormatting.GRAY;

                                    return Component.literal("[%s] %s — %s (%s, %,d chars)".formatted(
                                            entry.kind().label(), entry.sourceKey(), entry.summary(), age, entry.charCount()
                                    )).withStyle(color);
                                }
                        ))
                        .executes(context -> {
                            String id = StringArgumentType.getString(context, "id");
                            DebugDumps.findCapturedDump(id).ifPresentOrElse(
                                    DebugCommands::copyCapturedDump,
                                    () -> PlayerChat.warn("Captured dump '" + id + "' was not found.")
                            );
                            return 1;
                        })));

        return base;
    }

    private static void copyCapturedDump(CapturedDump entry) {
        var contentOpt = DebugDumps.readCapturedDump(entry);
        if (contentOpt.isEmpty()) {
            PlayerChat.warn("Captured dump '" + entry.id() + "' could not be read from disk.");
            return;
        }

        String label = entry.kind().label() + " " + entry.id();
        DumpClipboard.copyWithFeedback(entry, contentOpt.get(), label);
    }
}
