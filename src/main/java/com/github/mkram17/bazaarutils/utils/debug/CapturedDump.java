package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;

/** Metadata descriptor and formatting helpers for disk-captured debug dumps, snapshots, and error reports. */
public record CapturedDump(
        @NotNull String id,
        @NotNull Kind kind,
        @NotNull String sourceKey,
        @NotNull String summary,
        long capturedAtMs,
        int charCount,
        @NotNull Path filePath
) implements OffHeapFolderStorage.Entry {
    private static final int MAX_SUMMARY_LENGTH = 60;

    public enum Kind {
        DEBUG("debug", "md", false),
        SNAPSHOT("snapshot", "json", false),
        ERROR("error", "md", true);

        private final String label;
        private final String extension;
        private final boolean persistent;

        Kind(@NotNull String label, @NotNull String extension, boolean persistent) {
            this.label = label;
            this.extension = extension;
            this.persistent = persistent;
        }

        public @NotNull String label() {
            return label;
        }

        public @NotNull String extension() {
            return extension;
        }

        public boolean isPersistent() {
            return persistent;
        }
    }

    @Override
    public long storedAtMs() {
        return capturedAtMs;
    }

    /** Sanitizes {@code raw} for disk keys and strips any redundant {@code bazaar-utils} prefix. */
    public static @NotNull String sanitizeSourceKey(@Nullable String raw) {
        String cleaned = OffHeapFolderStorage.sanitizeFilenameSegment(raw, "dump");
        while (cleaned.startsWith("bazaar-utils-") || cleaned.startsWith("bazaarutils-")) {
            cleaned = cleaned.startsWith("bazaar-utils-")
                    ? cleaned.substring("bazaar-utils-".length())
                    : cleaned.substring("bazaarutils-".length());
        }
        cleaned = cleaned.replaceFirst("^-+", "");

        if (cleaned.isEmpty() || cleaned.equals("bazaar-utils") || cleaned.equals("bazaarutils")) {
            return "dump";
        }

        return cleaned;
    }

    public static @NotNull String truncateSummary(@NotNull String summary) {
        String singleLine = summary.replace('\n', ' ').replace('\r', ' ').trim();
        if (singleLine.length() <= MAX_SUMMARY_LENGTH) return singleLine;

        return singleLine.substring(0, MAX_SUMMARY_LENGTH - 1) + "…";
    }
}
