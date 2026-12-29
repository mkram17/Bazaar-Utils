package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump;
import com.github.mkram17.bazaarutils.utils.debug.CapturedDump.Kind;
import com.github.mkram17.bazaarutils.utils.debug.DiagnosticKey;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cross-session persistent off-heap storage for {@link Kind#ERROR} diagnostic reports
 * written under {@code config/bazaarutils/errors/}.
 */
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class ErrorReportStorage implements OnModuleInit {
    public static final int CAPACITY = 32;

    private static final @NotNull DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final @NotNull Pattern TIMESTAMPED_STEM =
            Pattern.compile("^(.+)-(\\d{8}-\\d{6})(?:-(\\d+))?$");

    private static final @NotNull Object ID_ALLOCATION_LOCK = new Object();
    private static final @NotNull Path DIRECTORY = FabricEnvironment.getModConfigDirOrTemp().resolve("errors");
    private static final @NotNull OffHeapFolderStorage<CapturedDump> STORAGE = OffHeapFolderStorage.persistent(
            "error-report",
            DIRECTORY,
            CAPACITY,
            FileIO.Format.MARKDOWN,
            ErrorReportStorage::parsePersistedEntry
    );

    @Override
    public void onModuleInit() {
        initialize();
    }

    public static @NotNull Path directory() {
        return DIRECTORY;
    }

    public static void initialize() {
        STORAGE.initialize();
    }

    public static @NotNull CapturedDump store(
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String summary,
            @NotNull String fencedMarkdown
    ) {
        synchronized (ID_ALLOCATION_LOCK) {
            long now = System.currentTimeMillis();
            String stamp = TIMESTAMP_FORMAT.format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()));
            String id = allocateUniqueId(sourceKey.fileStem() + "-" + stamp);
            Path filePath = Kind.ERROR.resolvePath(DIRECTORY, id);

            CapturedDump entry = new CapturedDump(
                    id,
                    Kind.ERROR,
                    sourceKey,
                    summary,
                    now,
                    fencedMarkdown.length(),
                    filePath
            );

            return STORAGE.store(entry, fencedMarkdown);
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

    private static @NotNull String allocateUniqueId(@NotNull String baseId) {
        if (!isIdTaken(baseId)) {
            return baseId;
        }

        int suffix = 2;
        while (isIdTaken(baseId + "-" + suffix)) {
            suffix++;
        }

        return baseId + "-" + suffix;
    }

    private static boolean isIdTaken(@NotNull String candidate) {
        return containsId(candidate) || Files.exists(Kind.ERROR.resolvePath(DIRECTORY, candidate));
    }

    private static @Nullable CapturedDump parsePersistedEntry(@NotNull Path filePath) {
        Optional<String> stemOpt = FileIO.Format.MARKDOWN.stripExtension(filePath);
        if (stemOpt.isEmpty()) return null;

        String stem = stemOpt.get();
        Matcher matcher = TIMESTAMPED_STEM.matcher(stem);
        if (!matcher.matches()) return null;

        String keyStem = DiagnosticKey.sanitizeSegment(matcher.group(1), "");
        if (keyStem.isEmpty()) return null;

        DiagnosticKey sourceKey = DiagnosticKey.persisted(keyStem);
        long capturedAtMs = parseTimestampMs(matcher.group(2), FileIO.lastModifiedOrZero(filePath));
        int sizeBytes = (int) Math.min(Integer.MAX_VALUE, FileIO.fileSizeOrZero(filePath));

        return new CapturedDump(
                stem,
                Kind.ERROR,
                sourceKey,
                "saved error report",
                capturedAtMs,
                sizeBytes,
                filePath
        );
    }

    private static long parseTimestampMs(@NotNull String timestamp, long fallbackMs) {
        try {
            return LocalDateTime.parse(timestamp, TIMESTAMP_FORMAT)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli();
        } catch (DateTimeParseException ignored) {
            return fallbackMs;
        }
    }
}
