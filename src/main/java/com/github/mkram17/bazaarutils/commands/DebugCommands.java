package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Command
public final class DebugCommands implements BazaarUtilsCommand {
    @Getter
    public final String commandName = "debug";

    @Getter
    public final Component description = Component.literal("Prints diagnostic snapshots for support triage.")
            .withStyle(ChatFormatting.GRAY);

    private final @NotNull DebugDumps debugDumps;

    public DebugCommands(@NotNull DebugDumps debugDumps) {
        this.debugDumps = debugDumps;
    }

    @Override
    public LiteralArgumentBuilder<FabricClientCommandSource> getCommandBuilder(
            LiteralArgumentBuilder<FabricClientCommandSource> base
    ) {
        base.executes(context -> {
            List<DebugDocument> bundled = debugDumps.bundled().stream()
                    .map(debugDumps::build)
                    .toList();

            debugDumps.send("bundle", DebugDocument.bundle("Bazaar Utils - Debug Bundle", bundled));
            return 1;
        });

        Map<String, LiteralArgumentBuilder<FabricClientCommandSource>> groups = new LinkedHashMap<>();
        for (DebugDumpEntry entry : debugDumps.all()) {
            DebugDumpTopic topic = entry.topic();

            if (topic.isGrouped()) {
                LiteralArgumentBuilder<FabricClientCommandSource> group =
                        groups.computeIfAbsent(topic.group(), ClientCommands::literal);
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(topic.leaf());

                debugDumps.configureCommand(entry, child);
                group.then(child);

                if (topic.isGroupDefault()) {
                    group.executes(context -> {
                        debugDumps.send(topic.key(), debugDumps.build(entry));
                        return 1;
                    });
                }
            } else {
                LiteralArgumentBuilder<FabricClientCommandSource> child = ClientCommands.literal(topic.leaf());
                debugDumps.configureCommand(entry, child);
                base.then(child);
            }
        }

        groups.values().forEach(base::then);
        base.then(buildCopySubcommand());

        return base;
    }

    private static @NotNull LiteralArgumentBuilder<FabricClientCommandSource> buildCopySubcommand() {
        return ClientCommands.literal("copy")
                .executes(context -> {
                    DebugDumps.latestCapturedDump().ifPresentOrElse(
                            DebugDumps::copyCapturedDump,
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
                                    DebugDumps::copyCapturedDump,
                                    () -> PlayerChat.warn("Captured dump '" + id + "' was not found.")
                            );
                            return 1;
                        }));
    }
}
