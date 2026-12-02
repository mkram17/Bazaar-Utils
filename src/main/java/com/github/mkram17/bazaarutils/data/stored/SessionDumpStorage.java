package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump.Kind;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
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
@Module
public final class SessionDumpStorage extends BUListener {
    public static final int CAPACITY = 16;

    private static final Path DIRECTORY = OffHeapFolderStorage.modConfigDir().resolve("dumps");
    private static final ConcurrentHashMap<String, AtomicInteger> KEY_SEQUENCES = new ConcurrentHashMap<>();
    private static final OffHeapFolderStorage<CapturedDump> STORAGE =
            OffHeapFolderStorage.ephemeral("session-dump", DIRECTORY, CAPACITY);

    public SessionDumpStorage() {
        initialize();
    }

    @Override
    protected void registerFabricEvents() {
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> clear());
    }

    public static @NotNull Path directory() {
        return DIRECTORY;
    }

    public static void initialize() {
        STORAGE.initialize();
    }

    public static void clear() {
        KEY_SEQUENCES.clear();
        STORAGE.clear();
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
