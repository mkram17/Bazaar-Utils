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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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
@NullMarked
@BazaarUtilsModule
public final class DebugDumps implements OnModuleInit, DebugDumpEntry.Context, ErrorReport.TopicResolver {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DebugDumps.class);
    private static final Set<Identifier> RESERVED_IDS = Set.of(
            DiagnosticKey.BUNDLE.id(),
            Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "copy")
    );

    private final Index index;

    public DebugDumps(List<DebugDumpEntry> entries) {
        this.index = buildIndex(entries);
    }

    // ── Lifecycle & Validation ────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        ErrorReport.setDefaultResolver(this);
        validate(DeveloperTools.IS_DEV);
    }

    @Override
    public Optional<DebugDocument> resolve(Identifier topicId) {
        return resolveTopic(topicId);
    }

    @Override
    public List<Identifier> baselineTopics() {
        return index.baselineTopics();
    }

    void validate(boolean failFast) {
        validateIndex(index, failFast);
    }

    static void validateIndex(Index index, boolean failFast) {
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
    private void onScreenKeyPressed(ScreenKeyPressedEvent.Pre event) {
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
            DebugDumpEntry.KeyedScreen<S> keyed,
            ScreenContext currentScreen
    ) {
        DebugDumpEntry.SnapshotExport<S> export = keyed.export();
        if (export == null || !export.hotkeyToggle().get()) return false;
        if (!export.screenMatcher().matches(currentScreen)) return false;

        exportSnapshot(keyed, export);
        return true;
    }

    public <S extends Debuggable.ScreenSnapshot> void exportSnapshot(
            DebugDumpEntry.KeyedScreen<S> keyed,
            DebugDumpEntry.SnapshotExport<S> export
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
    public Optional<String> inspectCommand(String screenId) {
        for (DebugDumpEntry.KeyedScreen<?> keyed : index.keyedScreens()) {
            if (keyed.history().find(screenId).isPresent()) {
                return Optional.of(keyed.topic().commandPath() + " " + screenId);
            }
        }
        return Optional.empty();
    }

    public List<DebugDumpEntry> all() {
        return index.all();
    }

    public List<DebugDumpEntry> bundled() {
        return index.bundled();
    }

    public List<DebugGroup> groups() {
        return index.groups();
    }

    public Optional<DebugDumpEntry> byId(Identifier id) {
        return Optional.ofNullable(index.byId().get(id));
    }

    public Optional<DebugDumpEntry> byTopic(DebugDumpTopic topic) {
        return byId(topic.id());
    }

    public Optional<DebugGroup> groupById(Identifier id) {
        return Optional.ofNullable(index.groupsById().get(id));
    }

    public Optional<DebugDumpEntry.KeyedScreen<?>> keyedScreen(Identifier id) {
        return byId(id)
                .filter(DebugDumpEntry.KeyedScreen.class::isInstance)
                .map(entry -> (DebugDumpEntry.KeyedScreen<?>) entry);
    }

    public Optional<DebugDumpEntry.KeyedScreen<?>> keyedScreen(DebugDumpTopic topic) {
        return keyedScreen(topic.id());
    }

    public Optional<DebugDocument> resolveTopic(Identifier id) {
        return byId(id).map(this::build);
    }

    public Optional<DebugDocument> resolveTopic(DebugDumpTopic topic) {
        return resolveTopic(topic.id());
    }

    public Optional<ResolvedDump> resolveGroup(Identifier id) {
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

    public List<String> validationErrors() {
        return index.validationErrors();
    }

    // ── Entry Interpreters & Delivery ─────────────────────────────────────────

    public DebugDocument build(DebugDumpEntry entry) {
        return switch (entry) {
            case DebugDumpEntry.Live(_, var title, var writer, _) -> {
                DebugBuilder builder = new DebugBuilder(title);
                writer.writeDebug(builder, this);
                yield builder.toDocument();
            }
            case DebugDumpEntry.KeyedScreen<?> keyed -> buildLatestKeyed(keyed);
        };
    }

    public void sendTopic(Identifier id) {
        byId(id).ifPresentOrElse(
                entry -> send(entry.topic(), build(entry)),
                () -> PlayerChat.warn("Debug topic '" + id + "' is not registered.")
        );
    }

    public void sendTopic(DebugDumpTopic topic) {
        sendTopic(topic.id());
    }

    public void sendGroup(Identifier id) {
        resolveGroup(id).ifPresentOrElse(
                resolved -> send(resolved.key(), resolved.document()),
                () -> PlayerChat.warn("Debug group '" + id + "' has no registered bundled topics.")
        );
    }

    public void sendScreenId(DebugDumpEntry.KeyedScreen<?> keyed, String screenId) {
        send(keyed.topic().qualified(screenId), buildForScreenId(keyed, screenId));
    }

    public void send(DiagnosticKey.Of<DiagnosticKey.Role.Dump> key, DebugDocument document) {
        String markdown = document.toFencedMarkdown();
        CapturedDump stored = SessionDumpStorage.storeDebug(key, document.title(), markdown);
        PlayerChat.info(document.toChatComponent(stored.id()));
    }

    // ── Captured Dump History ─────────────────────────────────────────────────

    public Optional<CapturedDump> findCapturedDump(String id) {
        Optional<CapturedDump> sessionMatch = SessionDumpStorage.get(id);
        if (sessionMatch.isPresent()) return sessionMatch;

        return ErrorReportStorage.get(id);
    }

    public Optional<CapturedDump> latestCapturedDump() {
        var lastSession = SessionDumpStorage.latest();
        var lastError = ErrorReportStorage.latest();

        if (lastSession.isEmpty()) return lastError;
        if (lastError.isEmpty()) return lastSession;

        return lastSession.get().capturedAtMs() >= lastError.get().capturedAtMs()
                ? lastSession
                : lastError;
    }

    /** Returns indexed session dumps and persisted error reports newest-first (zero disk I/O). */
    public List<CapturedDump> recentCapturedDumps() {
        List<CapturedDump> sessionEntries = SessionDumpStorage.recent();
        List<CapturedDump> errorEntries = ErrorReportStorage.recent();

        List<CapturedDump> combined = new ArrayList<>(sessionEntries.size() + errorEntries.size());
        combined.addAll(sessionEntries);
        combined.addAll(errorEntries);
        combined.sort(Comparator.comparingLong(CapturedDump::capturedAtMs).reversed());

        return List.copyOf(combined);
    }

    public Optional<String> readCapturedDump(CapturedDump entry) {
        return switch (entry.kind().tier()) {
            case SESSION -> SessionDumpStorage.readContent(entry);
            case PERSISTENT -> ErrorReportStorage.readContent(entry);
        };
    }

    public void copyCapturedDump(CapturedDump entry) {
        Optional<String> contentOpt = readCapturedDump(entry);
        if (contentOpt.isEmpty()) {
            PlayerChat.warn("Captured dump '" + entry.id() + "' could not be read from disk.");
            return;
        }

        String label = entry.kind().label() + " " + entry.id();
        ClipboardIO.copyWithFeedback(entry.filePath(), contentOpt.get(), label);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static Index buildIndex(List<DebugDumpEntry> injectedEntries) {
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

    private static String humanizeGroupTitle(Identifier groupId) {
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

    private static <S extends Debuggable.ScreenSnapshot> DebugDocument buildLatestKeyed(
            DebugDumpEntry.KeyedScreen<S> keyed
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

    static <S extends Debuggable.ScreenSnapshot> DebugDocument buildForScreenId(
            DebugDumpEntry.KeyedScreen<S> keyed,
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

    private static <S extends Debuggable.ScreenSnapshot> DebugDocument buildKeyedSnapshot(
            DebugDumpEntry.KeyedScreen<S> keyed,
            S snapshot,
            String subtitle
    ) {
        DebugBuilder builder = new DebugBuilder(keyed.title());
        snapshot.writeDebug(builder);
        builder.subtitle(subtitle);
        return builder.toDocument();
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /** Group auto-derived from ancestor path prefixes of registered {@link DebugDumpTopic}s. */
    public record DebugGroup(
            Identifier id,
            String displayTitle,
            List<DebugDumpEntry> entries,
            List<DebugDumpEntry> bundledEntries
    ) {
        public DiagnosticKey.Of<DiagnosticKey.Role.Dump> key() {
            return DiagnosticKey.dump(id);
        }

        public String documentTitle() {
            return "Bazaar Utils - " + displayTitle + " Bundle";
        }

        public String commandPath() {
            return "/bu debug " + id;
        }
    }

    public record ResolvedDump(DiagnosticKey.Of<DiagnosticKey.Role.Dump> key, DebugDocument document) {}

    private record Index(
            List<DebugDumpEntry> all,
            List<DebugDumpEntry> bundled,
            List<Identifier> baselineTopics,
            Map<Identifier, DebugDumpEntry> byId,
            List<DebugGroup> groups,
            Map<Identifier, DebugGroup> groupsById,
            List<DebugDumpEntry.KeyedScreen<?>> keyedScreens,
            List<String> validationErrors
    ) {}
}
