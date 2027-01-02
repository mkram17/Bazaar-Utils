package com.github.mkram17.bazaarutils.commands.debug;

import com.github.mkram17.bazaarutils.commands.RootCommand;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IdentifierArgument;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import lombok.Getter;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

@NullMarked
@RootCommand.Subcommand
public final class DebugCommands implements RootCommand.Child {
    @Getter
    public final String commandName = "debug";

    @Getter
    public final Component description = Component.literal("Prints diagnostic snapshots for support triage.")
            .withStyle(ChatFormatting.GRAY);

    private final DebugDumps debugDumps;

    public DebugCommands(DebugDumps debugDumps) {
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

            debugDumps.send(DiagnosticKey.BUNDLE, DebugDocument.bundle("Bazaar Utils - Debug Bundle", bundled));

            return 1;
        });

        base.then(buildCopySubcommand());
        base.then(ClientCommands.argument("target", TargetArgument.of(debugDumps))
                .executes(context -> {
                    Target target = TargetArgument.get(context, "target");

                    switch (target) {
                        case Target.Entry(var entry) -> debugDumps.sendTopic(entry.topic());
                        case Target.Group(var group) -> debugDumps.sendGroup(group.id());
                    }

                    return 1;
                })
                .then(ClientCommands.argument("screenId", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            Target target = TargetArgument.get(context, "target");

                            if (target instanceof Target.Entry(var entry)
                                    && entry instanceof DebugDumpEntry.KeyedScreen<?> keyed) {
                                return suggestScreenIds(keyed, context, builder);
                            }

                            return builder.buildFuture();
                        })
                        .executes(context -> {
                            Target target = TargetArgument.get(context, "target");
                            if (target instanceof Target.Entry(var entry)
                                    && entry instanceof DebugDumpEntry.KeyedScreen<?> keyed) {
                                String screenId = StringArgumentType.getString(context, "screenId");
                                debugDumps.sendScreenId(keyed, screenId);

                                return 1;
                            }

                            PlayerChat.warn("Debug topic '" + target.key().id() + "' does not accept a screen ID.");

                            return 0;
                        })));

        return base;
    }

    private static <S extends Debuggable.ScreenSnapshot> CompletableFuture<Suggestions> suggestScreenIds(
            DebugDumpEntry.KeyedScreen<S> keyed,
            CommandContext<FabricClientCommandSource> context,
            SuggestionsBuilder builder
    ) {
        long nowMs = System.currentTimeMillis();

        return IterableSuggestionProvider.of(
                keyed.history()::snapshot,
                keyed.history()::keyOf,
                snapshot -> {
                    String tooltip = snapshot.suggestionSummary() + " · " + TimeUtil.formatAge(nowMs, snapshot.capturedAtMs());

                    return () -> tooltip;
                }
        ).getSuggestions(context, builder);
    }

    private LiteralArgumentBuilder<FabricClientCommandSource> buildCopySubcommand() {
        return ClientCommands.literal("copy")
                .executes(context -> {
                    debugDumps.latestCapturedDump().ifPresentOrElse(
                            debugDumps::copyCapturedDump,
                            () -> PlayerChat.warn("No captured dumps available yet.")
                    );

                    return 1;
                })
                .then(ClientCommands.argument("id", StringArgumentType.word())
                        .suggests(IterableSuggestionProvider.of(
                                debugDumps::recentCapturedDumps,
                                CapturedDump::id,
                                entry -> entry.kind().label() + " " + entry.sourceKey().describe() + " " + entry.summary(),
                                entry -> entry.suggestionTooltip(System.currentTimeMillis())
                        ))
                        .executes(context -> {
                            String id = StringArgumentType.getString(context, "id");

                            debugDumps.findCapturedDump(id).ifPresentOrElse(
                                    debugDumps::copyCapturedDump,
                                    () -> PlayerChat.warn("Captured dump '" + id + "' was not found.")
                            );

                            return 1;
                        }));
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Algebraic target accepted by {@code /bu debug <target>}. */
    public sealed interface Target permits Target.Entry, Target.Group {
        DiagnosticKey.Of<DiagnosticKey.Role.Dump> key();

        String tooltip();

        record Entry(DebugDumpEntry entry) implements Target {
            @Override
            public DiagnosticKey.Of<DiagnosticKey.Role.Dump> key() {
                return entry.topic();
            }

            @Override
            public String tooltip() {
                return entry.topic().displayTitle();
            }
        }

        record Group(DebugDumps.DebugGroup group) implements Target {
            @Override
            public DiagnosticKey.Of<DiagnosticKey.Role.Dump> key() {
                return group.key();
            }

            @Override
            public String tooltip() {
                if (group.bundledEntries().isEmpty()) {
                    return group.displayTitle() + " (no bundled topics)";
                }

                String bundledLeaves = group.bundledEntries().stream()
                        .map(DebugDumpEntry::topic)
                        .map(DebugDumpTopic::leaf)
                        .collect(Collectors.joining(", "));

                return group.displayTitle() + " (" + bundledLeaves + ")";
            }
        }
    }

    /**
     * Live {@link IdentifierArgument}-backed Brigadier argument matching registered {@link DebugDumpEntry}s
     * and auto-derived {@link DebugDumps.DebugGroup}s, mirroring {@code DevEntryArgument}.
     */
    public static final class TargetArgument implements ArgumentType<Target> {
        private static final Collection<String> EXAMPLES = List.of(
                "bazaarutils:system/general",
                "bazaarutils:orders",
                "system/general",
                "orders"
        );

        private final IdentifierArgument<Target> delegate;

        private TargetArgument(DebugDumps debugDumps) {
            List<Target> allTargets = buildAllTargets(debugDumps);
            this.delegate = IdentifierArgument.<Target>of(
                            id -> debugDumps.byId(id)
                                    .<Target>map(Target.Entry::new)
                                    .or(() -> debugDumps.groupById(id).map(Target.Group::new)),
                            () -> allTargets,
                            target -> target.key().id())
                    .withTooltip(target -> target::tooltip)
                    .withUnknownMessage(id -> Component.literal("Unknown debug target: " + id))
                    .withExamples(EXAMPLES);
        }

        public static TargetArgument of(DebugDumps debugDumps) {
            return new TargetArgument(debugDumps);
        }

        public static Target get(CommandContext<?> context, String name) {
            return context.getArgument(name, Target.class);
        }

        @Override
        public Target parse(StringReader reader) throws CommandSyntaxException {
            return delegate.parse(reader);
        }

        @Override
        public <S> CompletableFuture<Suggestions> listSuggestions(
                CommandContext<S> context,
                SuggestionsBuilder builder
        ) {
            return delegate.listSuggestions(context, builder);
        }

        @Override
        public Collection<String> getExamples() {
            return delegate.getExamples();
        }

        private static List<Target> buildAllTargets(DebugDumps debugDumps) {
            List<Target> targets = new ArrayList<>();

            for (DebugDumps.DebugGroup group : debugDumps.groups()) {
                targets.add(new Target.Group(group));
            }

            for (DebugDumpEntry entry : debugDumps.all()) {
                targets.add(new Target.Entry(entry));
            }

            targets.sort(Comparator.comparing(target -> target.key().id().toString()));

            return List.copyOf(targets);
        }
    }
}
