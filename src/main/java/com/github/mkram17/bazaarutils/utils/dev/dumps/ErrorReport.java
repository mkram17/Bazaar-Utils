package com.github.mkram17.bazaarutils.utils.dev.dumps;

import com.github.mkram17.bazaarutils.generated.BazaarUtilsDebugDumps;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Lazy declarative diagnostic report attached to {@code PlayerChat.error(...)}.
 * Entries are recorded cheaply on the caller thread and materialized only if the banner is delivered.
 */
public final class ErrorReport {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ErrorReport.class);
    private static final ErrorReport GENERAL = new ErrorReport(List.of());

    private sealed interface Entry {
        record Field(String name, @Nullable Object value) implements Entry {}
        record ItemSnapshot(String label, int slotIndex, @Nullable ItemStack copy) implements Entry {}
        record Topic(String topic) implements Entry {}
    }

    private final List<Entry> entries;

    private ErrorReport(List<Entry> entries) {
        this.entries = entries;
    }

    public static @NotNull ErrorReport general() {
        return GENERAL;
    }

    public static @NotNull ErrorReport create() {
        return new ErrorReport(new ArrayList<>());
    }

    public static @NotNull ErrorReport withTopics(@NotNull String... topics) {
        return create().attach(topics);
    }

    public @NotNull ErrorReport field(@NotNull String name, @Nullable Object value) {
        entries.add(new Entry.Field(name, value));
        return this;
    }

    public @NotNull ErrorReport item(@NotNull String label, @Nullable ItemStack stack) {
        return item(label, -1, stack);
    }

    public @NotNull ErrorReport item(@NotNull String label, int slotIndex, @Nullable ItemStack stack) {
        ItemStack snapshot = (stack == null || stack.isEmpty()) ? null : stack.copy();
        entries.add(new Entry.ItemSnapshot(label, slotIndex, snapshot));
        return this;
    }

    public @NotNull ErrorReport attach(@NotNull String... topics) {
        for (String topic : topics) {
            entries.add(new Entry.Topic(topic));
        }
        return this;
    }

    public @NotNull String render(@NotNull String sourceKey, @NotNull String message, @Nullable Throwable cause) {
        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - Error Report [" + sourceKey + "]");
        root.field("Time", TimeUtil.formatLocalTime(System.currentTimeMillis()))
                .field("Message", message);
        if (cause != null) {
            root.field("Exception", cause.getClass().getSimpleName() + ": "
                    + Objects.requireNonNullElse(cause.getMessage(), "no message"));
        }

        for (Entry entry : entries) {
            switch (entry) {
                case Entry.Field field -> root.field(field.name(), field.value());
                case Entry.ItemSnapshot item -> appendItem(root, item);
                case Entry.Topic topic -> attachTopic(root, topic.topic());
            }
        }

        attachTopic(root, "general");
        return root.copyValue();
    }

    private static void appendItem(DebugDumpBuilder.RootDump root, Entry.ItemSnapshot item) {
        String slotSuffix = item.slotIndex() >= 0 ? " (slot#" + item.slotIndex() + ")" : "";

        if (item.copy() == null) {
            root.field(item.label(), (item.slotIndex() >= 0 ? "slot#" + item.slotIndex() + " " : "") + "<empty>");
            return;
        }

        String name = Util.stripFormatCodes(item.copy().getHoverName().getString());
        List<String> lore = LoreParser.lines(item.copy()).stream()
                .map(line -> Util.stripFormatCodes(line.getString()))
                .toList();

        root.section(item.label() + slotSuffix, section -> {
            section.field("Name", name);
            section.list("Lore", list -> {
                if (lore.isEmpty()) list.item("<empty>");
                else lore.forEach(list::item);
            });
        });
    }

    private static void attachTopic(DebugDumpBuilder.RootDump root, String topic) {
        for (Object collected : BazaarUtilsDebugDumps.collected) {
            if (collected instanceof DebugDumpProvider provider && provider.topic().equals(topic)) {
                try {
                    root.appendDump(provider.build());
                } catch (Exception exception) {
                    LOG.warn("Failed to attach debug dump '{}' to error report", topic, exception);
                    root.field("Attach Failed (" + topic + ")", exception.getClass().getSimpleName() + ": "
                            + Objects.requireNonNullElse(exception.getMessage(), "no message"));
                }
                return;
            }
        }

        root.field("Unknown Topic", topic);
    }
}