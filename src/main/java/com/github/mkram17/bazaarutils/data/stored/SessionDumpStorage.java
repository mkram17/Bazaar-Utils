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
import org.jspecify.annotations.NullMarked;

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
@NullMarked
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class SessionDumpStorage implements OnModuleInit, OnClientStopping {
    public static final int CAPACITY = 16;

    private static final Path DIRECTORY = FabricEnvironment.getModConfigDirOrTemp().resolve("dumps");
    private static final ConcurrentHashMap<String, AtomicInteger> KEY_SEQUENCES = new ConcurrentHashMap<>();
    private static final OffHeapFolderStorage<CapturedDump> STORAGE =
            OffHeapFolderStorage.ephemeral("session-dump", DIRECTORY, CAPACITY);

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        STORAGE.initialize();
    }

    @Override
    public void onClientStopping(Minecraft client) {
        KEY_SEQUENCES.clear();
        STORAGE.clear();
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public static Path directory() {
        return DIRECTORY;
    }

    public static CapturedDump storeDebug(
            DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            String summary,
            String fencedMarkdown
    ) {
        return store(Kind.DEBUG, sourceKey, summary, fencedMarkdown);
    }

    public static CapturedDump storeSnapshot(
            DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            String summary,
            String prettyJson
    ) {
        return store(Kind.SNAPSHOT, sourceKey, summary, prettyJson);
    }

    public static Optional<CapturedDump> get(String id) {
        return STORAGE.get(id);
    }

    public static Optional<CapturedDump> latest() {
        return STORAGE.latest();
    }

    public static List<CapturedDump> recent() {
        return STORAGE.recentNewestFirst();
    }

    public static Optional<String> readContent(CapturedDump entry) {
        return STORAGE.readContent(entry);
    }

    public static boolean containsId(String id) {
        return STORAGE.containsId(id);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static CapturedDump store(
            Kind kind,
            DiagnosticKey.Of<DiagnosticKey.Role.Dump> sourceKey,
            String summary,
            String content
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
