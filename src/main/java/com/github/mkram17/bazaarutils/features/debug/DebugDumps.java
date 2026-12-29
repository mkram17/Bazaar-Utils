package com.github.mkram17.bazaarutils.features.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.ClipboardIO;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenKeyPressedEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Host module, interpreter, F9 snapshot exporter, and lookup registry over injected
 * {@link DebugDumpEntry} instances and captured dump/error stores.
 */
@BazaarUtilsModule
public final class DebugDumps implements OnModuleInit, DebugDumpEntry.Context, ErrorReport.TopicResolver {
    private static final @NotNull BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DebugDumps.class);
    private static final @NotNull Set<Identifier> RESERVED_IDS = Set.of(
            DiagnosticKey.BUNDLE.id(),
            Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "copy")
    );

    private final @NotNull Index index;

    public DebugDumps(@NotNull List<DebugDumpEntry> entries) {
        this.index = buildIndex(entries);
    }

    // ── Lifecycle & Validation ────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        ErrorReport.setDefaultResolver(this);
        validate(DeveloperTools.IS_DEV);
    }

    @Override
    public @NotNull Optional<DebugDocument> resolve(@NotNull Identifier topicId) {
        return resolveTopic(topicId);
    }

    @Override
    public @NotNull List<Identifier> baselineTopics() {
        return index.baselineTopics();
    }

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

    // ── F9 Snapshot Hotkey ────────────────────────────────────────────────────

    @Subscription
    @OnlyOnSkyBlock
    private void onScreenKeyPressed(@NotNull ScreenKeyPressedEvent.Pre event) {
        if (event.getKey() != InputConstants.KEY_F9) return;

        var currentScreen = ScreenManager.getInstance().current();
        if (currentScreen.isEmpty()) return;

        for (DebugDumpEntry.KeyedScreen<?> keyed : index.keyedScreens()) {
            if (tryExportSnapshot(keyed, currentScreen.get())) {
                event.cancel();
                return;
            }
        }
    }

    private <S extends Debuggable.ScreenSnapshot> boolean tryExportSnapshot(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @NotNull ScreenContext currentScreen
    ) {
        DebugDumpEntry.SnapshotExport<S> export = keyed.export();
        if (export == null || !export.hotkeyToggle().get()) return false;
        if (!export.screenMatcher().matches(currentScreen)) return false;

        exportSnapshot(keyed, export);
        return true;
    }

    public <S extends Debuggable.ScreenSnapshot> void exportSnapshot(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @NotNull DebugDumpEntry.SnapshotExport<S> export
    ) {
        DebugDumpTopic topic = keyed.topic();
        Optional<S> activeSnapshot = keyed.activeSnapshot().get();
        if (activeSnapshot.isEmpty()) {
            PlayerChat.warn("No active " + topic.leaf() + " screen snapshot is loaded yet.");
            return;
        }

        try {
            String prettyJson = JsonIO.encodePretty(export.codec(), activeSnapshot.get());
            String label = topic.key() + " JSON snapshot";
            CapturedDump stored = SessionDumpStorage.storeSnapshot(topic, label, prettyJson);
            ClipboardIO.copyWithFeedback(stored.filePath(), prettyJson, label);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ErrorSource.of("debug/dumps/snapshot_capture", ScreenHistoryAudit.TOPIC).with(topic),
                    "Failed to capture " + topic.key() + " JSON snapshot",
                    exception);
        }
    }

    // ── Context & Registry Queries ────────────────────────────────────────────

    @Override
    public @NotNull Optional<String> inspectCommand(@NotNull String screenId) {
        for (DebugDumpEntry.KeyedScreen<?> keyed : index.keyedScreens()) {
            if (keyed.history().find(screenId).isPresent()) {
                return Optional.of(keyed.topic().commandPath() + " " + screenId);
            }
        }
        return Optional.empty();
    }

    public @NotNull List<DebugDumpEntry> all() {
        return index.all();
    }

    public @NotNull List<DebugDumpEntry> bundled() {
        return index.bundled();
    }

    public @NotNull List<DebugGroup> groups() {
        return index.groups();
    }

    public @NotNull Optional<DebugDumpEntry> byId(@NotNull Identifier id) {
        return Optional.ofNullable(index.byId().get(id));
    }

    public @NotNull Optional<DebugDumpEntry> byTopic(@NotNull DebugDumpTopic topic) {
        return byId(topic.id());
    }

    public @NotNull Optional<DebugGroup> groupById(@NotNull Identifier id) {
        return Optional.ofNullable(index.groupsById().get(id));
    }

    public @NotNull Optional<DebugDumpEntry.KeyedScreen<?>> keyedScreen(@NotNull Identifier id) {
        return byId(id)
                .filter(DebugDumpEntry.KeyedScreen.class::isInstance)
                .map(entry -> (DebugDumpEntry.KeyedScreen<?>) entry);
    }

    public @NotNull Optional<DebugDumpEntry.KeyedScreen<?>> keyedScreen(@NotNull DebugDumpTopic topic) {
        return keyedScreen(topic.id());
    }

    public @NotNull Optional<DebugDocument> resolveTopic(@NotNull Identifier id) {
        return byId(id).map(this::build);
    }

    public @NotNull Optional<DebugDocument> resolveTopic(@NotNull DebugDumpTopic topic) {
        return resolveTopic(topic.id());
    }

    public @NotNull Optional<ResolvedDump> resolveGroup(@NotNull Identifier id) {
        DebugGroup group = index.groupsById().get(id);
        if (group == null || group.bundledEntries().isEmpty()) {
            return Optional.empty();
        }
        if (group.bundledEntries().size() == 1) {
            DebugDumpEntry single = group.bundledEntries().getFirst();
            return Optional.of(new ResolvedDump(single.topic(), build(single)));
        }

        List<DebugDocument> documents = group.bundledEntries().stream()
                .map(this::build)
                .toList();
        return Optional.of(new ResolvedDump(group.key(), DebugDocument.bundle(group.documentTitle(), documents)));
    }

    public @NotNull List<String> validationErrors() {
        return index.validationErrors();
    }

    // ── Entry Interpreters & Delivery ─────────────────────────────────────────

    public @NotNull DebugDocument build(@NotNull DebugDumpEntry entry) {
        return switch (entry) {
            case DebugDumpEntry.Live(_, var title, var writer, _) -> {
                DebugBuilder builder = new DebugBuilder(title);
                writer.writeDebug(builder, this);
                yield builder.toDocument();
            }
            case DebugDumpEntry.KeyedScreen<?> keyed -> buildLatestKeyed(keyed);
        };
    }

    public void sendTopic(@NotNull Identifier id) {
        byId(id).ifPresentOrElse(
                entry -> send(entry.topic(), build(entry)),
                () -> PlayerChat.warn("Debug topic '" + id + "' is not registered.")
        );
    }

    public void sendTopic(@NotNull DebugDumpTopic topic) {
        sendTopic(topic.id());
    }

    public void sendGroup(@NotNull Identifier id) {
        resolveGroup(id).ifPresentOrElse(
                resolved -> send(resolved.key(), resolved.document()),
                () -> PlayerChat.warn("Debug group '" + id + "' has no registered bundled topics.")
        );
    }

    public void sendScreenId(@NotNull DebugDumpEntry.KeyedScreen<?> keyed, @NotNull String screenId) {
        send(keyed.topic().qualified(screenId), buildForScreenId(keyed, screenId));
    }

    public void send(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> key, @NotNull DebugDocument document) {
        String markdown = document.toFencedMarkdown();
        CapturedDump stored = SessionDumpStorage.storeDebug(key, document.title(), markdown);
        PlayerChat.info(document.toChatComponent(stored.id()));
    }

    // ── Captured Dump History ─────────────────────────────────────────────────

    public @NotNull Optional<CapturedDump> findCapturedDump(@NotNull String id) {
        Optional<CapturedDump> sessionMatch = SessionDumpStorage.get(id);
        if (sessionMatch.isPresent()) return sessionMatch;

        return ErrorReportStorage.get(id);
    }

    public @NotNull Optional<CapturedDump> latestCapturedDump() {
        var lastSession = SessionDumpStorage.latest();
        var lastError = ErrorReportStorage.latest();

        if (lastSession.isEmpty()) return lastError;
        if (lastError.isEmpty()) return lastSession;

        return lastSession.get().capturedAtMs() >= lastError.get().capturedAtMs()
                ? lastSession
                : lastError;
    }

    /** Returns indexed session dumps and persisted error reports newest-first (zero disk I/O). */
    public @NotNull List<CapturedDump> recentCapturedDumps() {
        List<CapturedDump> sessionEntries = SessionDumpStorage.recent();
        List<CapturedDump> errorEntries = ErrorReportStorage.recent();

        List<CapturedDump> combined = new ArrayList<>(sessionEntries.size() + errorEntries.size());
        combined.addAll(sessionEntries);
        combined.addAll(errorEntries);
        combined.sort(Comparator.comparingLong(CapturedDump::capturedAtMs).reversed());

        return List.copyOf(combined);
    }

    public @NotNull Optional<String> readCapturedDump(@NotNull CapturedDump entry) {
        return switch (entry.kind().tier()) {
            case SESSION -> SessionDumpStorage.readContent(entry);
            case PERSISTENT -> ErrorReportStorage.readContent(entry);
        };
    }

    public void copyCapturedDump(@NotNull CapturedDump entry) {
        Optional<String> contentOpt = readCapturedDump(entry);
        if (contentOpt.isEmpty()) {
            PlayerChat.warn("Captured dump '" + entry.id() + "' could not be read from disk.");
            return;
        }

        String label = entry.kind().label() + " " + entry.id();
        ClipboardIO.copyWithFeedback(entry.filePath(), contentOpt.get(), label);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static @NotNull Index buildIndex(@NotNull List<DebugDumpEntry> injectedEntries) {
        List<DebugDumpEntry> entries = new ArrayList<>();
        Map<Identifier, DebugDumpEntry> byId = new LinkedHashMap<>();
        List<DebugDumpEntry.KeyedScreen<?>> keyedScreens = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (DebugDumpEntry entry : injectedEntries) {
            Identifier id = entry.topic().id();
            if (RESERVED_IDS.contains(id)) {
                errors.add("Reserved DebugDumpEntry id " + id + " (from " + entry + ")");
                continue;
            }

            DebugDumpEntry previous = byId.putIfAbsent(id, entry);
            if (previous != null) {
                errors.add("Duplicate DebugDumpEntry for topic " + id
                        + " (kept " + previous + ", ignored " + entry + ")");
                continue;
            }

            entries.add(entry);
            if (entry instanceof DebugDumpEntry.KeyedScreen<?> keyed) {
                keyedScreens.add(keyed);
            }
        }

        Map<Identifier, List<DebugDumpEntry>> groupMembers = new TreeMap<>(Comparator.comparing(Identifier::toString));
        for (DebugDumpEntry entry : entries) {
            for (Identifier prefix : entry.topic().groupPrefixes()) {
                if (RESERVED_IDS.contains(prefix)) {
                    errors.add("Reserved DebugGroup id " + prefix + " derived from " + entry);
                    continue;
                }
                groupMembers.computeIfAbsent(prefix, ignored -> new ArrayList<>()).add(entry);
            }
        }

        for (Identifier topicId : byId.keySet()) {
            if (groupMembers.containsKey(topicId)) {
                errors.add("DebugDumpEntry topic " + topicId + " collides with derived group prefix");
            }
        }

        Map<Identifier, DebugGroup> groupsById = new LinkedHashMap<>(groupMembers.size());
        List<DebugGroup> groups = new ArrayList<>(groupMembers.size());
        for (Map.Entry<Identifier, List<DebugDumpEntry>> groupEntry : groupMembers.entrySet()) {
            Identifier groupId = groupEntry.getKey();
            List<DebugDumpEntry> allMembers = List.copyOf(groupEntry.getValue());
            List<DebugDumpEntry> bundledMembers = allMembers.stream()
                    .filter(entry -> entry.topic().isBundled())
                    .toList();
            DebugGroup group = new DebugGroup(groupId, humanizeGroupTitle(groupId), allMembers, bundledMembers);
            groupsById.put(groupId, group);
            groups.add(group);
        }

        List<DebugDumpEntry> bundled = entries.stream()
                .filter(entry -> entry.topic().isBundled())
                .toList();

        List<Identifier> baselineTopics = entries.stream()
                .filter(DebugDumpEntry::includedInErrorReports)
                .map(entry -> entry.topic().id())
                .toList();

        return new Index(
                List.copyOf(entries),
                bundled,
                baselineTopics,
                Collections.unmodifiableMap(byId),
                List.copyOf(groups),
                Collections.unmodifiableMap(groupsById),
                List.copyOf(keyedScreens),
                List.copyOf(errors)
        );
    }

    private static @NotNull String humanizeGroupTitle(@NotNull Identifier groupId) {
        String[] parts = groupId.getPath().split("[/_-]+");
        StringBuilder builder = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!builder.isEmpty()) builder.append(' ');
            builder.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                builder.append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return builder.isEmpty() ? groupId.getPath() : builder.toString();
    }

    private static <S extends Debuggable.ScreenSnapshot> @NotNull DebugDocument buildLatestKeyed(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed
    ) {
        Optional<S> active = keyed.activeSnapshot().get();
        if (active.isPresent()) {
            return buildKeyedSnapshot(keyed, active.get(), "");
        }

        Optional<S> historical = keyed.history().latest();
        if (historical.isPresent()) {
            S snapshot = historical.get();
            return buildKeyedSnapshot(keyed, snapshot, "[" + keyed.history().keyOf(snapshot) + "]");
        }

        return DebugBuilder.build(
                keyed.title(),
                dump -> dump.field("Status", "No " + keyed.topic().leaf() + " snapshot captured in this session")
        );
    }

    static <S extends Debuggable.ScreenSnapshot> @NotNull DebugDocument buildForScreenId(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @Nullable String screenId
    ) {
        if (screenId == null || screenId.isBlank()) {
            return buildLatestKeyed(keyed);
        }

        Optional<S> activeMatch = keyed.activeSnapshot().get()
                .filter(snapshot -> screenId.equals(snapshot.screenId()));
        if (activeMatch.isPresent()) {
            return buildKeyedSnapshot(keyed, activeMatch.get(), "[" + screenId + "]");
        }

        return keyed.history().find(screenId)
                .map(snapshot -> buildKeyedSnapshot(keyed, snapshot, "[" + screenId + "]"))
                .orElseGet(() -> DebugBuilder.build(
                        keyed.title() + " [" + screenId + "]",
                        dump -> dump.field("Status", "No " + keyed.topic().leaf() + " snapshot found for screen id " + screenId)
                ));
    }

    private static <S extends Debuggable.ScreenSnapshot> @NotNull DebugDocument buildKeyedSnapshot(
            @NotNull DebugDumpEntry.KeyedScreen<S> keyed,
            @NotNull S snapshot,
            @NotNull String subtitle
    ) {
        DebugBuilder builder = new DebugBuilder(keyed.title());
        snapshot.writeDebug(builder);
        builder.subtitle(subtitle);
        return builder.toDocument();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Group auto-derived from ancestor path prefixes of registered {@link DebugDumpTopic}s. */
    public record DebugGroup(
            @NotNull Identifier id,
            @NotNull String displayTitle,
            @NotNull List<DebugDumpEntry> entries,
            @NotNull List<DebugDumpEntry> bundledEntries
    ) {
        public @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> key() {
            return DiagnosticKey.dump(id);
        }

        public @NotNull String documentTitle() {
            return "Bazaar Utils - " + displayTitle + " Bundle";
        }

        public @NotNull String commandPath() {
            return "/bu debug " + id;
        }
    }

    public record ResolvedDump(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> key, @NotNull DebugDocument document) {}

    private record Index(
            @NotNull List<DebugDumpEntry> all,
            @NotNull List<DebugDumpEntry> bundled,
            @NotNull List<Identifier> baselineTopics,
            @NotNull Map<Identifier, DebugDumpEntry> byId,
            @NotNull List<DebugGroup> groups,
            @NotNull Map<Identifier, DebugGroup> groupsById,
            @NotNull List<DebugDumpEntry.KeyedScreen<?>> keyedScreens,
            @NotNull List<String> validationErrors
    ) {}
}
