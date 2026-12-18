package com.github.mkram17.bazaarutils.utils.dumps;

import com.github.mkram17.bazaarutils.features.dev.DebugDumps;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Lazy declarative diagnostic report attached to {@code PlayerChat.error(...)}.
 * Entries and timestamp are recorded cheaply on the caller thread and materialized only if the banner is delivered.
 */
public final class ErrorReport {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ErrorReport.class);
    private static final String MOD_PACKAGE_PREFIX = "com.github.mkram17.bazaarutils.";
    private static final int MAX_TOP_FRAMES = 2;
    private static final int MAX_MOD_FRAMES = 4;

    private sealed interface Entry {
        record Field(String name, @Nullable Object value) implements Entry {}
        record ItemSnapshot(String label, int slotIndex, @Nullable ItemStack copy) implements Entry {}
        record Topic(DebugDumpTopic topic) implements Entry {}
    }

    private final Instant capturedAt;
    private final List<Entry> entries;

    private ErrorReport() {
        this.capturedAt = Instant.now();
        this.entries = Collections.synchronizedList(new ArrayList<>());
    }

    public static @NotNull ErrorReport create() {
        return new ErrorReport();
    }

    public static @NotNull ErrorReport withTopics(@NotNull DebugDumpTopic... topics) {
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

    public @NotNull ErrorReport attach(@NotNull DebugDumpTopic... topics) {
        for (DebugDumpTopic topic : topics) {
            entries.add(new Entry.Topic(topic));
        }

        return this;
    }

    /**
     * Relativizes {@code path} against the Minecraft game directory or replaces the user's home
     * directory prefix with {@code ~} so OS usernames are not exposed in shared reports.
     */
    public static @NotNull String sanitizePath(@Nullable Path path) {
        if (path == null) return "<null>";

        Path normalized = path.toAbsolutePath().normalize();
        Path gameDir = resolveGameDir();
        if (gameDir != null && normalized.startsWith(gameDir)) {
            return "<gameDir>/" + gameDir.relativize(normalized).toString().replace('\\', '/');
        }

        String userHome = System.getProperty("user.home");
        if (userHome != null && !userHome.isBlank()) {
            Path homePath = Path.of(userHome).toAbsolutePath().normalize();
            if (normalized.startsWith(homePath)) {
                return "~/" + homePath.relativize(normalized).toString().replace('\\', '/');
            }
        }

        return normalized.getFileName() != null ? normalized.getFileName().toString() : normalized.toString();
    }

    private static @Nullable Path resolveGameDir() {
        try {
            return FabricLoader.getInstance().getGameDir().toAbsolutePath().normalize();
        } catch (IllegalStateException | LinkageError ignored) {
            return null;
        }
    }

    public @NotNull String render(@NotNull String sourceKey, @NotNull String message, @Nullable Throwable cause) {
        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - Error Report [" + sourceKey + "]")
                .field("Time", capturedAt)
                .field("Message", message);
        if (cause != null) {
            appendException(root, cause);
        }

        List<Entry> snapshot;
        synchronized (entries) {
            snapshot = List.copyOf(entries);
        }

        Set<DebugDumpTopic> attachedTopics = EnumSet.noneOf(DebugDumpTopic.class);
        for (Entry entry : snapshot) {
            switch (entry) {
                case Entry.Field field -> root.field(field.name(), field.value());
                case Entry.ItemSnapshot item -> appendItem(root, item);
                case Entry.Topic topic -> {
                    if (attachedTopics.add(topic.topic())) {
                        attachTopic(root, topic.topic());
                    }
                }
            }
        }

        if (attachedTopics.add(DebugDumpTopic.GENERAL)) {
            attachTopic(root, DebugDumpTopic.GENERAL);
        }
        return root.copyValue();
    }

    private static void appendException(DebugDumpBuilder.RootDump root, Throwable cause) {
        Throwable unwrapped = unwrapAsyncWrapper(cause);
        root.field("Exception", formatThrowableSummary(unwrapped));

        Throwable rootCause = findRootCause(unwrapped);
        if (rootCause != unwrapped) {
            root.field("Root Cause", formatThrowableSummary(rootCause));
        }

        List<String> frames = selectDiagnosticFrames(rootCause);
        if (!frames.isEmpty()) {
            root.list("Stack Trace", list -> frames.forEach(list::item));
        }
    }

    private static Throwable unwrapAsyncWrapper(Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null
                && current.getCause() != current) {
            current = current.getCause();
        }
        return current;
    }

    private static Throwable findRootCause(Throwable throwable) {
        Throwable current = throwable;
        int depth = 0;
        while (current.getCause() != null && current.getCause() != current && depth < 16) {
            current = current.getCause();
            depth++;
        }
        return current;
    }

    private static String formatThrowableSummary(Throwable throwable) {
        return throwable.getClass().getSimpleName() + ": "
                + Objects.requireNonNullElse(throwable.getMessage(), "no message");
    }

    private static List<String> selectDiagnosticFrames(Throwable throwable) {
        StackTraceElement[] trace = throwable.getStackTrace();
        if (trace == null || trace.length == 0) return List.of();

        Set<String> selected = new LinkedHashSet<>();
        for (int index = 0; index < Math.min(MAX_TOP_FRAMES, trace.length); index++) {
            selected.add(trace[index].toString());
        }

        int modFramesAdded = 0;
        for (StackTraceElement frame : trace) {
            if (frame.getClassName().startsWith(MOD_PACKAGE_PREFIX)) {
                if (selected.add(frame.toString())) {
                    modFramesAdded++;
                    if (modFramesAdded >= MAX_MOD_FRAMES) break;
                }
            }
        }

        return List.copyOf(selected);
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

    private static void attachTopic(DebugDumpBuilder.RootDump root, DebugDumpTopic topic) {
        DebugDumps.byTopic(topic).ifPresentOrElse(
                provider -> {
                    try {
                        root.appendDump(provider.build());
                    } catch (Exception exception) {
                        LOG.warn("Failed to attach debug dump '{}' to error report", topic.key(), exception);
                        root.field("Attach Failed (" + topic.key() + ")", exception.getClass().getSimpleName() + ": "
                                + Objects.requireNonNullElse(exception.getMessage(), "no message"));
                    }
                },
                () -> root.field("Unknown Topic", topic.key())
        );
    }
}