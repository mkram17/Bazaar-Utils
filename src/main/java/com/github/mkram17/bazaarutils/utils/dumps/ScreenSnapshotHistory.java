package com.github.mkram17.bazaarutils.utils.dumps;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Shared 16-entry bounded history and {@link DebugDumpProvider} scaffolding for screen snapshots.
 *
 * <p>Deduplicates snapshot lookup, live-vs-recorded dump resolution, and Brigadier {@code screenId}
 * suggestion formatting across screen-backed APIs ({@code RenderedOrdersAPI}, {@code SellableAPI}).
 */
public final class ScreenSnapshotHistory<S> {
    public static final int DEFAULT_CAPACITY = 16;

    private final BoundedHistory<S> history = new BoundedHistory<>(DEFAULT_CAPACITY);
    private final @NotNull String dumpTitlePrefix;
    private final @NotNull String missingStatusPrefix;
    private final @NotNull Function<S, String> screenIdExtractor;
    private final @NotNull BiFunction<String, S, DebugDumpBuilder.RootDump> dumpRenderer;
    private final @NotNull BiFunction<S, Long, String> suggestionTooltipFormatter;

    public ScreenSnapshotHistory(
            @NotNull String dumpTitlePrefix,
            @NotNull String missingStatusPrefix,
            @NotNull Function<S, String> screenIdExtractor,
            @NotNull BiFunction<String, S, DebugDumpBuilder.RootDump> dumpRenderer,
            @NotNull BiFunction<S, Long, String> suggestionTooltipFormatter
    ) {
        this.dumpTitlePrefix = dumpTitlePrefix;
        this.missingStatusPrefix = missingStatusPrefix;
        this.screenIdExtractor = screenIdExtractor;
        this.dumpRenderer = dumpRenderer;
        this.suggestionTooltipFormatter = suggestionTooltipFormatter;
    }

    public void record(@NotNull S snapshot) {
        history.record(snapshot);
    }

    public @NotNull List<S> recent() {
        return history.snapshot();
    }

    public @NotNull Optional<S> find(@NotNull String screenId) {
        return history.findFirst(snapshot -> screenIdExtractor.apply(snapshot).equals(screenId));
    }

    public void clear() {
        history.clear();
    }

    public @NotNull DebugDumpBuilder.RootDump buildLiveDump(@NotNull Supplier<S> liveSupplier) {
        return dumpRenderer.apply(dumpTitlePrefix, liveSupplier.get());
    }

    public @NotNull DebugDumpBuilder.RootDump buildLatestOrLiveDump(@NotNull Supplier<S> liveSupplier) {
        return history.latest()
                .map(snapshot -> dumpRenderer.apply(
                        dumpTitlePrefix + " [" + screenIdExtractor.apply(snapshot) + "]",
                        snapshot))
                .orElseGet(() -> buildLiveDump(liveSupplier));
    }

    public @NotNull DebugDumpBuilder.RootDump buildDumpForScreenId(
            @Nullable String id,
            @NotNull Supplier<S> liveSupplier
    ) {
        if (id == null || id.isBlank()) {
            return buildLiveDump(liveSupplier);
        }

        Optional<S> snapshotOpt = find(id);
        if (snapshotOpt.isEmpty()) {
            var root = DebugDumpBuilder.root(dumpTitlePrefix + " [" + id + "]");
            root.field("Status", missingStatusPrefix + id);

            return root;
        }

        return dumpRenderer.apply(dumpTitlePrefix + " [" + id + "]", snapshotOpt.get());
    }

    public @NotNull SuggestionProvider<FabricClientCommandSource> suggestScreenIds() {
        return (context, builder) -> {
            long nowMs = System.currentTimeMillis();
            return IterableSuggestionProvider.of(
                    this::recent,
                    screenIdExtractor,
                    snapshot -> {
                        String tooltip = suggestionTooltipFormatter.apply(snapshot, nowMs);
                        return () -> tooltip;
                    }
            ).getSuggestions(context, builder);
        };
    }

    public @NotNull ScreenSnapshotProvider provider(@NotNull DebugDumpTopic topic, @NotNull Supplier<S> liveSupplier) {
        String commandPrefix = topic.commandPath() + " ";
        SuggestionProvider<FabricClientCommandSource> suggestions = suggestScreenIds();

        return new ScreenSnapshotProvider() {
            @Override
            public @NotNull DebugDumpTopic topic() {
                return topic;
            }

            @Override
            public boolean includeInBundle() {
                return false;
            }

            @Override
            public void configureCommand(@NotNull LiteralArgumentBuilder<FabricClientCommandSource> node) {
                node.executes(context -> {
                    buildLatestOrLiveDump(liveSupplier).withSourceKey(topic.key()).send();
                    return 1;
                }).then(ClientCommands.argument("screenId", StringArgumentType.word())
                        .suggests(suggestions)
                        .executes(context -> {
                            String screenId = StringArgumentType.getString(context, "screenId");
                            buildDumpForScreenId(screenId, liveSupplier)
                                    .withSourceKey(topic.key() + "-" + screenId)
                                    .send();
                            return 1;
                        }));
            }

            @Override
            public @NotNull DebugDumpBuilder.RootDump build() {
                return buildLatestOrLiveDump(liveSupplier).withSourceKey(topic.key());
            }

            @Override
            public @Nullable String inspectCommand(@NotNull String screenId) {
                return find(screenId).isPresent() ? commandPrefix + screenId : null;
            }

            @Override
            public String toString() {
                return "ScreenSnapshotProvider[" + topic.key() + "]";
            }
        };
    }
}
