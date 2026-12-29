package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;
import com.google.common.base.CharMatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;

/** Metadata descriptor for disk-captured debug dumps, JSON snapshots, and error reports. */
public record CapturedDump(
        @NotNull String id,
        @NotNull Kind kind,
        @NotNull DiagnosticKey sourceKey,
        @NotNull String summary,
        long capturedAtMs,
        int charCount,
        @NotNull Path filePath
) implements OffHeapFolderStorage.Entry {
    private static final int MAX_SUMMARY_LENGTH = 60;

    public CapturedDump {
        summary = normalizeSummary(summary);
    }

    @Override
    public long storedAtMs() {
        return capturedAtMs;
    }

    @Override
    public @NotNull FileIO.Format format() {
        return kind.format();
    }

    public @NotNull Component suggestionTooltip(long nowMs) {
        return kind.suggestionTooltip(this, nowMs);
    }

    private static @NotNull String normalizeSummary(@NotNull String raw) {
        String singleLine = CharMatcher.whitespace().collapseFrom(raw.trim(), ' ');
        if (singleLine.length() <= MAX_SUMMARY_LENGTH) {
            return singleLine;
        }
        return singleLine.substring(0, MAX_SUMMARY_LENGTH - 1) + "…";
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    public enum Tier {
        SESSION,
        PERSISTENT
    }

    public enum Kind implements StringRepresentable {
        DEBUG("debug", FileIO.Format.MARKDOWN, ChatFormatting.GRAY, Tier.SESSION),
        SNAPSHOT("snapshot", FileIO.Format.JSON, ChatFormatting.AQUA, Tier.SESSION),
        ERROR("error", FileIO.Format.MARKDOWN, ChatFormatting.RED, Tier.PERSISTENT);

        private final @NotNull String label;
        private final @NotNull FileIO.Format format;
        private final @NotNull ChatFormatting chatColor;
        private final @NotNull Tier tier;

        Kind(
                @NotNull String label,
                @NotNull FileIO.Format format,
                @NotNull ChatFormatting chatColor,
                @NotNull Tier tier
        ) {
            this.label = label;
            this.format = format;
            this.chatColor = chatColor;
            this.tier = tier;
        }

        public @NotNull String label() {
            return label;
        }

        @Override
        public @NotNull String getSerializedName() {
            return label;
        }

        public @NotNull FileIO.Format format() {
            return format;
        }

        public @NotNull String extension() {
            return format.extension();
        }

        public @NotNull ChatFormatting chatColor() {
            return chatColor;
        }

        public @NotNull Tier tier() {
            return tier;
        }

        public boolean isPersistent() {
            return tier == Tier.PERSISTENT;
        }

        public @NotNull Path resolvePath(@NotNull Path directory, @NotNull String id) {
            return format.resolve(directory, id);
        }

        public @NotNull Component suggestionTooltip(@NotNull CapturedDump entry, long nowMs) {
            String age = TimeUtil.formatAge(nowMs, entry.capturedAtMs());
            return Component.literal("[%s] %s — %s (%s, %,d chars)".formatted(
                    label, entry.sourceKey().describe(), entry.summary(), age, entry.charCount()
            )).withStyle(chatColor);
        }
    }
}
