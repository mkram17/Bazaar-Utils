package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump.Kind;
import com.github.mkram17.bazaarutils.utils.debug.DebugClipboard;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DebugScreenSnapshot;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Ephemeral off-heap storage for in-session {@link Kind#DEBUG} markdown dumps and
 * {@link Kind#SNAPSHOT} JSON snapshots under {@code config/bazaarutils/dumps/}.
 *
 * <p>Only bounded entry metadata stays in memory; payloads live on disk until copied on demand
 * and are wiped at client startup and shutdown.
 */
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class SessionDumpStorage implements OnModuleInit, OnClientStopping {
    public static final int CAPACITY = 16;

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SessionDumpStorage.class);
    private static final Gson PRETTY_GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path DIRECTORY = OffHeapFolderStorage.modConfigDir().resolve("dumps");
    private static final ConcurrentHashMap<String, AtomicInteger> KEY_SEQUENCES = new ConcurrentHashMap<>();
    private static final OffHeapFolderStorage<CapturedDump> STORAGE =
            OffHeapFolderStorage.ephemeral("session-dump", DIRECTORY, CAPACITY);

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        STORAGE.initialize();
    }

    @Override
    public void onClientStopping(@NotNull Minecraft client) {
        KEY_SEQUENCES.clear();
        STORAGE.clear();
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public static @NotNull Path directory() {
        return DIRECTORY;
    }

    public static @NotNull CapturedDump storeDebug(
            @NotNull String sourceKey,
            @NotNull String summary,
            @NotNull String fencedMarkdown
    ) {
        return store(Kind.DEBUG, sourceKey, summary, fencedMarkdown);
    }

    public static @NotNull CapturedDump storeSnapshot(
            @NotNull String sourceKey,
            @NotNull String summary,
            @NotNull String prettyJson
    ) {
        return store(Kind.SNAPSHOT, sourceKey, summary, prettyJson);
    }

    /** Encodes an active {@link DebugScreenSnapshot} to pretty JSON, persists it, and copies it to the clipboard. */
    public static <S extends DebugScreenSnapshot> void copySnapshot(
            @NotNull DebugDumpTopic topic,
            @NotNull Codec<S> codec,
            @NotNull Optional<S> activeSnapshot
    ) {
        if (activeSnapshot.isEmpty()) {
            PlayerChat.warn("No active " + topic.leaf() + " screen snapshot is loaded yet.");
            return;
        }

        String key = topic.key();
        try {
            S snapshot = activeSnapshot.get();
            JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, snapshot)
                    .getOrThrow(message -> new IllegalStateException("Failed to encode debug snapshot: " + message));
            String prettyJson = PRETTY_GSON.toJson(encoded);
            String label = key + " JSON snapshot";

            CapturedDump stored = storeSnapshot(key, label, prettyJson);
            DebugClipboard.copyWithFeedback(stored, prettyJson, label);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    "screen-dump-capture:" + key,
                    "Failed to capture " + key + " JSON snapshot",
                    exception,
                    ErrorReport.withTopics(DebugDumpTopic.SCREEN_HISTORY));
        }
    }

    public static @NotNull Optional<CapturedDump> get(@NotNull String id) {
        return STORAGE.get(id);
    }

    public static @NotNull Optional<CapturedDump> latest() {
        return STORAGE.latest();
    }

    public static @NotNull List<CapturedDump> recent() {
        return STORAGE.recentNewestFirst();
    }

    public static @NotNull Optional<String> readContent(@NotNull CapturedDump entry) {
        return STORAGE.readContent(entry);
    }

    public static boolean containsId(@NotNull String id) {
        return STORAGE.containsId(id);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static @NotNull CapturedDump store(
            @NotNull Kind kind,
            @NotNull String sourceKey,
            @NotNull String summary,
            @NotNull String content
    ) {
        long now = System.currentTimeMillis();
        String safeKey = CapturedDump.sanitizeSourceKey(sourceKey);
        int sequence = KEY_SEQUENCES.computeIfAbsent(safeKey, ignored -> new AtomicInteger(0)).incrementAndGet();
        String id = safeKey + "-" + sequence;
        Path filePath = directory().resolve(id + "." + kind.extension());

        CapturedDump entry = new CapturedDump(
                id,
                kind,
                safeKey,
                CapturedDump.truncateSummary(summary),
                now,
                content.length(),
                filePath
        );

        return STORAGE.store(entry, content);
    }
}
