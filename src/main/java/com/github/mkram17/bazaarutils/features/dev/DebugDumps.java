package com.github.mkram17.bazaarutils.features.dev;

import com.github.mkram17.bazaarutils.data.stored.ErrorReportStorage;
import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.generated.BazaarUtilsDebugDumps;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.dumps.CapturedDump;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ScreenSnapshotProvider;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Host module and lookup facade over {@link BazaarUtilsDebugDumps#collected} as well as
 * captured dump/error history in {@link SessionDumpStorage} and {@link ErrorReportStorage}.
 */
@Module
public final class DebugDumps {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(DebugDumps.class);

    private record Snapshot(
            List<DebugDumpProvider> all,
            List<DebugDumpProvider> bundled,
            Map<DebugDumpTopic, DebugDumpProvider> byTopic,
            List<ScreenSnapshotProvider> screenProviders
    ) {}

    private static volatile @Nullable Snapshot cached;

    public DebugDumps() {
        BazaarUtilsDebugDumps.init();
    }

    public static @NotNull List<DebugDumpProvider> all() {
        return snapshot().all();
    }

    public static @NotNull List<DebugDumpProvider> bundled() {
        return snapshot().bundled();
    }

    public static @NotNull Optional<DebugDumpProvider> byTopic(@NotNull DebugDumpTopic topic) {
        return Optional.ofNullable(snapshot().byTopic().get(topic));
    }

    public static @NotNull List<ScreenSnapshotProvider> screenSnapshotProviders() {
        return snapshot().screenProviders();
    }

    public static @Nullable String inspectCommand(@NotNull String screenId) {
        for (ScreenSnapshotProvider provider : screenSnapshotProviders()) {
            String command = provider.inspectCommand(screenId);
            if (command != null) return command;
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

    private static Snapshot snapshot() {
        Snapshot current = cached;
        if (current != null) return current;

        synchronized (DebugDumps.class) {
            if (cached != null) return cached;

            // Idempotent guard so pre-init ErrorReports can attach dumps before BazaarUtilsModules.init().
            BazaarUtilsDebugDumps.init();

            List<DebugDumpProvider> providers = new ArrayList<>();
            Map<DebugDumpTopic, DebugDumpProvider> topicMap = new EnumMap<>(DebugDumpTopic.class);
            List<ScreenSnapshotProvider> screenProviders = new ArrayList<>();

            for (Object collected : BazaarUtilsDebugDumps.collected) {
                if (!(collected instanceof DebugDumpProvider provider)) continue;

                DebugDumpProvider previous = topicMap.putIfAbsent(provider.topic(), provider);
                if (previous != null) {
                    LOG.warn("Duplicate @DebugDump provider for topic {}: keeping {}, ignoring {}",
                            provider.topic().key(), previous, provider);
                    continue;
                }

                providers.add(provider);
                if (provider instanceof ScreenSnapshotProvider screenProvider) {
                    screenProviders.add(screenProvider);
                }
            }

            List<DebugDumpProvider> bundled = providers.stream()
                    .filter(DebugDumpProvider::includeInBundle)
                    .sorted(Comparator.comparingInt(DebugDumpProvider::bundleOrder)
                            .thenComparing(provider -> provider.topic().key()))
                    .toList();

            cached = new Snapshot(
                    List.copyOf(providers),
                    bundled,
                    Collections.unmodifiableMap(topicMap),
                    List.copyOf(screenProviders)
            );

            return cached;
        }
    }
}