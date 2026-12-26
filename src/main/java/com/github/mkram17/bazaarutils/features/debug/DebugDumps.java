package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsDebugDumps;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugClipboard;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DebugScreenSnapshot;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.commands.IterableSuggestionProvider;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Host module, interpreter, and lookup registry over collected {@link DebugDumpEntry} instances,
 * as well as captured dump history in {@link SessionDumpStorage} and {@link ErrorReportStorage}.
 */
@Module
public final class DebugDumps {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DebugDumps.class);
    private static final Index EMPTY = new Index(List.of(), List.of(), Map.of(), List.of(), List.of());

    private static volatile @Nullable DebugDumps instance;
    private static volatile @NotNull Index activeIndex = EMPTY;

    private final @NotNull Index index;

    public DebugDumps() {
        this(collectRegisteredEntries());
        instance = this;
        validate(DeveloperTools.IS_DEV);
    }

    public DebugDumps(@NotNull List<DebugDumpEntry> entries) {
        this.index = buildIndex(entries);
        activeIndex = this.index;
        ErrorReport.setDefaultResolver(this::resolveTopic);
    }

    public static @NotNull DebugDumps getInstance() {
        DebugDumps current = instance;
        if (current != null) return current;

        synchronized (DebugDumps.class) {
            if (instance == null) {
                instance = new DebugDumps();
            }
            return instance;
        }
    }

    private static @NotNull List<DebugDumpEntry> collectRegisteredEntries() {
        BazaarUtilsDebugDumps.init();
        List<DebugDumpEntry> entries = new ArrayList<>();
        for (Object collected : BazaarUtilsDebugDumps.collected) {
            if (collected instanceof DebugDumpEntry entry) {
                entries.add(entry);
            }
        }
        return entries;
    }

    // ── Lifecycle & Validation ────────────────────────────────────────────────

    void validate(boolean failFast) {
        validateIndex(index, failFast);
    }

    static void validateIndex(@NotNull Index index, boolean failFast) {
        if (index.validationErrors().isEmpty()) return;

        String summary = String.join("; ", index.validationErrors());
        if (failFast) {
            throw new IllegalStateException("DebugDumps validation failed: " + summary);
        }

        for (String error : index.validationErrors()) {
            LOG.error("DebugDumps validation error: {}", error);
        }
    }

    // ── Registry Queries ──────────────────────────────────────────────────────

    public @NotNull List<DebugDumpEntry> all() {
        return index.all();
    }

    public @NotNull List<DebugDumpEntry> bundled() {
        return index.bundled();
    }

    public @NotNull Optional<DebugDumpEntry> byTopic(@NotNull DebugDumpTopic topic) {
        return Optional.ofNullable(index.byTopic().get(topic));
    }

    public @NotNull Optional<DebugDocument> resolveTopic(@NotNull DebugDumpTopic topic) {
        return byTopic(topic).map(this::build);
    }

    public @NotNull List<String> validationErrors() {
        return index.validationErrors();
    }

    // ── Entry Interpreters & Delivery ─────────────────────────────────────────

    public @NotNull DebugDocument build(@NotNull DebugDumpEntry entry) {
        return switch (entry) {
            case DebugDumpEntry.Live(var topic, var writer) -> DebugBuilder.build(topic.documentTitle(), writer);
            case DebugDumpEntry.KeyedScreen<?> keyed -> buildLatestKeyed(keyed);
        };
    }

    public void configureCommand(
            @NotNull DebugDumpEntry entry,
            @NotNull LiteralArgumentBuilder<FabricClientCommandSource> node
    ) {
        switch (entry) {
            case DebugDumpEntry.Live live -> node.executes(context -> {
                send(live.topic().key(), build(live));
                return 1;
            });

            case DebugDumpEntry.KeyedScreen<?> keyed -> {
                SuggestionProvider<FabricClientCommandSource> suggestions = suggestScreenIds(keyed);
                node.executes(context -> {
                    send(keyed.topic().key(), build(keyed));
                    return 1;
                }).then(ClientCommands.argument("screenId", StringArgumentType.word())
                        .suggests(suggestions)
                        .executes(context -> {
                            String screenId = StringArgumentType.getString(context, "screenId");
                            send(keyed.topic().key() + "-" + screenId, buildForScreenId(keyed, screenId));
                            return 1;
                        }));
            }
        }
    }

    public void send(@NotNull String sourceKey, @NotNull DebugDocument document) {
        String key = sourceKey.isBlank() ? document.title() : sourceKey;
        CapturedDump stored = SessionDumpStorage.storeDebug(key, document.title(), document.toFencedMarkdown());
        PlayerChat.info(document.toChatComponent(stored.id()));
    }

    // ── Captured Dump History ─────────────────────────────────────────────────

    public static @Nullable String inspectCommand(@NotNull String screenId) {
        for (DebugDumpEntry.KeyedScreen<?> keyed : activeIndex.keyedScreens()) {
            if (keyed.history().find(screenId).isPresent()) {
                return keyed.topic().commandPath() + " " + screenId;
            }
        }

        return null;
    }

    public static @NotNull Optional<CapturedDump> findCapturedDump(@NotNull String id) {
        return SessionDumpStorage.get(id).or(() -> ErrorReportStorage.get(id));
    }

    public static @NotNull Optional<CapturedDump> latestCapturedDump() {
        var lastSession = SessionDumpStorage.latest();
        var lastError = ErrorReportStorage.latest();

        if (lastSession.isEmpty()) return lastError;
        if (lastError.isEmpty()) return lastSession;

        return lastSession.get().capturedAtMs() >= lastError.get().capturedAtMs()
                ? lastSession
                : lastError;
    }

    /** Returns indexed session dumps and persisted error reports newest-first (zero disk I/O). */
    public static @NotNull List<CapturedDump> recentCapturedDumps() {
        List<CapturedDump> sessionEntries = SessionDumpStorage.recent();
        List<CapturedDump> errorEntries = ErrorReportStorage.recent();

        List<CapturedDump> combined = new ArrayList<>(sessionEntries.size() + errorEntries.size());
        combined.addAll(sessionEntries);
        combined.addAll(errorEntries);
        combined.sort(Comparator.comparingLong(CapturedDump::capturedAtMs).reversed());

        return List.copyOf(combined);
    }

    public static @NotNull Optional<String> readCapturedDump(@NotNull CapturedDump entry) {
        return entry.kind().isPersistent()
                ? ErrorReportStorage.readContent(entry)
                : SessionDumpStorage.readContent(entry);
    }

    public static void copyCapturedDump(@NotNull CapturedDump entry) {
        Optional<String> contentOpt = readCapturedDump(entry);
        if (contentOpt.isEmpty()) {
            PlayerChat.warn("Captured dump '" + entry.id() + "' could not be read from disk.");
            return;
        }

        String label = entry.kind().label() + " " + entry.id();
        DebugClipboard.copyWithFeedback(entry, contentOpt.get(), label);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static @NotNull Index buildIndex(@NotNull List<DebugDumpEntry> injectedEntries) {
        List<DebugDumpEntry> entries = new ArrayList<>();
        Map<DebugDumpTopic, DebugDumpEntry> topicMap = new EnumMap<>(DebugDumpTopic.class);
        List<DebugDumpEntry.KeyedScreen<?>> keyedScreens = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (DebugDumpEntry entry : injectedEntries) {
            DebugDumpEntry previous = topicMap.putIfAbsent(entry.topic(), entry);
            if (previous != null) {
                errors.add("Duplicate DebugDumpEntry for topic " + entry.topic().key()
                        + " (kept " + previous + ", ignored " + entry + ")");
                continue;
            }

            entries.add(entry);
            if (entry instanceof DebugDumpEntry.KeyedScreen<?> keyed) {
                keyedScreens.add(keyed);
            }
        }

        Set<DebugDumpTopic> missing = topicMap.isEmpty()
                ? EnumSet.allOf(DebugDumpTopic.class)
                : EnumSet.complementOf(EnumSet.copyOf(topicMap.keySet()));
        if (!missing.isEmpty()) {
            String missingKeys = missing.stream()
                    .map(DebugDumpTopic::key)
                    .collect(Collectors.joining(", "));
            errors.add("Missing DebugDumpEntry registrations for topics: " + missingKeys);
        }

        Map<String, DebugDumpTopic> groupDefaults = new HashMap<>();
        for (DebugDumpTopic topic : DebugDumpTopic.values()) {
            if (topic.isGrouped() && topic.isGroupDefault()) {
                DebugDumpTopic existing = groupDefaults.putIfAbsent(topic.group(), topic);
                if (existing != null) {
                    errors.add("Multiple groupDefault topics for group '" + topic.group() + "': "
                            + existing.key() + " and " + topic.key());
                }
            }
        }

        entries.sort(Comparator.comparingInt(entry -> entry.topic().ordinal()));

        List<DebugDumpEntry> bundled = entries.stream()
                .filter(entry -> entry.topic().isBundled())
                .toList();

        return new Index(
                List.copyOf(entries),
                bundled,
                Collections.unmodifiableMap(topicMap),
                List.copyOf(keyedScreens),
                List.copyOf(errors)
        );
    }

    private static <S extends DebugScreenSnapshot> @NotNull DebugDocument buildLatestKeyed(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed
    ) {
        Optional<S> active = keyed.activeSnapshot().get();
        if (active.isPresent()) {
            return buildKeyedSnapshot(keyed, active.get(), "");
        }

        Optional<S> historical = keyed.history().latest();
        if (historical.isPresent()) {
            S snapshot = historical.get();
            return buildKeyedSnapshot(keyed, snapshot, " [" + keyed.history().keyOf(snapshot) + "]");
        }

        return DebugBuilder.build(
                keyed.topic().documentTitle(),
                dump -> dump.field("Status", "No " + keyed.topic().leaf() + " snapshot captured in this session")
        );
    }

    static <S extends DebugScreenSnapshot> @NotNull DebugDocument buildForScreenId(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @Nullable String screenId
    ) {
        if (screenId == null || screenId.isBlank()) {
            return buildLatestKeyed(keyed);
        }

        Optional<S> activeMatch = keyed.activeSnapshot().get()
                .filter(snapshot -> screenId.equals(snapshot.screenId()));
        if (activeMatch.isPresent()) {
            return buildKeyedSnapshot(keyed, activeMatch.get(), " [" + screenId + "]");
        }

        return keyed.history().find(screenId)
                .map(snapshot -> buildKeyedSnapshot(keyed, snapshot, " [" + screenId + "]"))
                .orElseGet(() -> DebugBuilder.build(
                        keyed.topic().documentTitle() + " [" + screenId + "]",
                        dump -> dump.field("Status", "No " + keyed.topic().leaf() + " snapshot found for screen id " + screenId)
                ));
    }

    private static <S extends DebugScreenSnapshot> @NotNull DebugDocument buildKeyedSnapshot(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @NotNull S snapshot,
            @NotNull String titleSuffix
    ) {
        DebugBuilder builder = new DebugBuilder(keyed.topic().documentTitle());
        snapshot.appendTo(builder);
        if (!titleSuffix.isEmpty()) {
            builder.title(builder.title() + titleSuffix);
        }
        return builder.toDocument();
    }

    private static <S extends DebugScreenSnapshot> @NotNull SuggestionProvider<FabricClientCommandSource> suggestScreenIds(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed
    ) {
        return (context, builder) -> {
            long nowMs = System.currentTimeMillis();
            return IterableSuggestionProvider.of(
                    keyed.history()::snapshot,
                    keyed.history()::keyOf,
                    snapshot -> {
                        String tooltip = snapshot.suggestionSummary() + " · " + TimeUtil.formatAge(nowMs, snapshot.capturedAtMs());
                        return () -> tooltip;
                    }
            ).getSuggestions(context, builder);
        };
    }

    // ── Internal Types ────────────────────────────────────────────────────────

    private record Index(
            @NotNull List<DebugDumpEntry> all,
            @NotNull List<DebugDumpEntry> bundled,
            @NotNull Map<DebugDumpTopic, DebugDumpEntry> byTopic,
            @NotNull List<DebugDumpEntry.KeyedScreen<?>> keyedScreens,
            @NotNull List<String> validationErrors
    ) {}
}
