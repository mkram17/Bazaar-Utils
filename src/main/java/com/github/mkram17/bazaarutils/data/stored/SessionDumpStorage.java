package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump.Kind;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure ephemeral off-heap storage for in-session {@link Kind#DEBUG} markdown dumps and
 * {@link Kind#SNAPSHOT} JSON snapshots under {@code config/bazaarutils/dumps/}.
 *
 * <p>Only bounded entry metadata stays in memory; payloads live on disk until copied on demand
 * and are wiped at client startup and shutdown.
 */
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class SessionDumpStorage implements OnModuleInit, OnClientStopping {
    public static final int CAPACITY = 16;

    private static final @NotNull Path DIRECTORY = FabricEnvironment.getModConfigDirOrTemp().resolve("dumps");
    private static final @NotNull ConcurrentHashMap<String, AtomicInteger> KEY_SEQUENCES = new ConcurrentHashMap<>();
    private static final @NotNull OffHeapFolderStorage<CapturedDump> STORAGE =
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
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            @NotNull String summary,
            @NotNull String fencedMarkdown
    ) {
        return store(Kind.DEBUG, sourceKey, summary, fencedMarkdown);
    }

    public static @NotNull CapturedDump storeSnapshot(
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            @NotNull String summary,
            @NotNull String prettyJson
    ) {
        return store(Kind.SNAPSHOT, sourceKey, summary, prettyJson);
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
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            @NotNull String summary,
            @NotNull String content
    ) {
        long now = System.currentTimeMillis();
        String stem = sourceKey.fileStem();
        int sequence = KEY_SEQUENCES.computeIfAbsent(stem, ignored -> new AtomicInteger(0)).incrementAndGet();
        String id = stem + "-" + sequence;
        Path filePath = kind.resolvePath(directory(), id);

        CapturedDump entry = new CapturedDump(
                id,
                kind,
                sourceKey,
                summary,
                now,
                content.length(),
                filePath
        );

        return STORAGE.store(entry, content);
    }
}
