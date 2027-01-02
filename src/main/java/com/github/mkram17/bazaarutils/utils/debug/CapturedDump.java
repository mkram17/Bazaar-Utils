package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.storage.OffHeapFolderStorage;

import com.google.common.base.CharMatcher;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;

import java.nio.file.Path;

/** Metadata descriptor for disk-captured debug dumps, JSON snapshots, and error reports. */
@NullMarked
public record CapturedDump(
        String id,
        Kind kind,
        DiagnosticKey sourceKey,
        String summary,
        long capturedAtMs,
        int charCount,
        Path filePath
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
    public FileIO.Format format() {
        return kind.format();
    }

    public Component suggestionTooltip(long nowMs) {
        return kind.suggestionTooltip(this, nowMs);
    }

    private static String normalizeSummary(String raw) {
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

        private final String label;
        private final FileIO.Format format;
        private final ChatFormatting chatColor;
        private final Tier tier;

        Kind(
                String label,
                FileIO.Format format,
                ChatFormatting chatColor,
                Tier tier
        ) {
            this.label = label;
            this.format = format;
            this.chatColor = chatColor;
            this.tier = tier;
        }

        public String label() {
            return label;
        }

        @Override
        public String getSerializedName() {
            return label;
        }

        public FileIO.Format format() {
            return format;
        }

        public String extension() {
            return format.extension();
        }

        public ChatFormatting chatColor() {
            return chatColor;
        }

        public Tier tier() {
            return tier;
        }

        public boolean isPersistent() {
            return tier == Tier.PERSISTENT;
        }

        public Path resolvePath(Path directory, String id) {
            return format.resolve(directory, id);
        }

        public Component suggestionTooltip(CapturedDump entry, long nowMs) {
            String age = TimeUtil.formatAge(nowMs, entry.capturedAtMs());

            return Component.literal("[%s] %s — %s (%s, %,d chars)".formatted(
                    label, entry.sourceKey().describe(), entry.summary(), age, entry.charCount()
            )).withStyle(chatColor);
        }
    }
}
