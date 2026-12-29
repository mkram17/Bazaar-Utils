package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;
import com.google.common.collect.Sets;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;

/**
 * Lazy declarative diagnostic report attached to {@code PlayerChat.error(...)}.
 * Entries and timestamp are recorded cheaply on the caller thread and materialized only if captured.
 */
public final class ErrorReport {
    private static final @NotNull BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ErrorReport.class);
    private static final @NotNull String MOD_PACKAGE_PREFIX = "com.github.mkram17.bazaarutils.";
    private static final int MAX_TOP_FRAMES = 2;
    private static final int MAX_MOD_FRAMES = 4;

    private static volatile @Nullable TopicResolver defaultResolver = null;

    private final @NotNull Instant capturedAt;
    private final @NotNull List<Entry> entries;

    private ErrorReport() {
        this.capturedAt = Instant.now();
        this.entries = Collections.synchronizedList(new ArrayList<>());
    }

    // ── Factories & Configuration ─────────────────────────────────────────────

    public static void setDefaultResolver(@Nullable TopicResolver resolver) {
        defaultResolver = resolver;
    }

    public static @NotNull ErrorReport create() {
        return new ErrorReport();
    }

    public static @NotNull ErrorReport withTopics(@NotNull DebugDumpTopic... topics) {
        return create().attach(topics);
    }

    public static @NotNull ErrorReport withTopics(@NotNull Identifier... topicIds) {
        return create().attach(topicIds);
    }

    // ── Report Building ───────────────────────────────────────────────────────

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
            entries.add(new Entry.Topic(topic.id()));
        }

        return this;
    }

    public @NotNull ErrorReport attach(@NotNull Identifier... topicIds) {
        for (Identifier topicId : topicIds) {
            entries.add(new Entry.Topic(topicId));
        }

        return this;
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    public @NotNull String render(@NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey, @NotNull String message, @Nullable Throwable cause) {
        return render(sourceKey, message, cause, defaultResolver);
    }

    public @NotNull String render(
            @NotNull DiagnosticKey.Of<DiagnosticKey.Role.Error> sourceKey,
            @NotNull String message,
            @Nullable Throwable cause,
            @Nullable TopicResolver resolver
    ) {
        List<Entry> snapshot;
        synchronized (entries) {
            snapshot = List.copyOf(entries);
        }

        DebugDocument document = DebugBuilder.build("Bazaar Utils - Error Report [" + sourceKey.describe() + "]", report -> {
            report.field("Time", capturedAt);
            report.field("Message", message);
            if (cause != null) {
                appendException(report, cause);
            }

            Set<Identifier> attachedTopics = new LinkedHashSet<>();
            for (Entry entry : snapshot) {
                switch (entry) {
                    case Entry.Field field -> report.field(field.name(), field.value());
                    case Entry.ItemSnapshot item -> appendItem(report, item);
                    case Entry.Topic topic -> {
                        if (attachedTopics.add(topic.topicId())) {
                            appendTopic(report, topic.topicId(), resolver);
                        }
                    }
                }
            }

            for (Identifier defaultTopic : sourceKey.defaultTopics()) {
                if (attachedTopics.add(defaultTopic)) {
                    appendTopic(report, defaultTopic, resolver);
                }
            }

            if (resolver != null) {
                for (Identifier baselineTopic : resolver.baselineTopics()) {
                    if (attachedTopics.add(baselineTopic)) {
                        appendTopic(report, baselineTopic, resolver);
                    }
                }
            }
        });

        return document.toFencedMarkdown();
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static void appendException(@NotNull DebugBuilder report, @NotNull Throwable cause) {
        Throwable unwrapped = unwrapWhile(
                cause,
                current -> current instanceof CompletionException || current instanceof ExecutionException);
        report.field("Exception", Describable.formatThrowable(unwrapped));

        Throwable rootCause = unwrapWhile(unwrapped, ignored -> true);
        if (rootCause != unwrapped) {
            report.field("Root Cause", Describable.formatThrowable(rootCause));
        }

        List<String> frames = selectDiagnosticFrames(rootCause);
        if (!frames.isEmpty()) {
            report.list("Stack Trace", frames);
        }
    }

    private static @NotNull Throwable unwrapWhile(
            @NotNull Throwable throwable,
            @NotNull Predicate<Throwable> shouldStep
    ) {
        Set<Throwable> visited = Sets.newIdentityHashSet();
        Throwable current = throwable;
        visited.add(current);
        while (shouldStep.test(current)
                && current.getCause() != null
                && visited.add(current.getCause())) {
            current = current.getCause();
        }
        return current;
    }

    private static @NotNull List<String> selectDiagnosticFrames(@NotNull Throwable throwable) {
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

    private static void appendItem(@NotNull DebugBuilder report, @NotNull Entry.ItemSnapshot item) {
        String slotSuffix = item.slotIndex() >= 0 ? " (slot#" + item.slotIndex() + ")" : "";

        if (item.copy() == null) {
            report.field(item.label(), (item.slotIndex() >= 0 ? "slot#" + item.slotIndex() + " " : "") + "<empty>");
            return;
        }

        String name = Util.stripFormatCodes(item.copy().getHoverName().getString());
        List<String> lore = LoreParser.lines(item.copy()).stream()
                .map(line -> Util.stripFormatCodes(line.getString()))
                .toList();

        report.section(item.label() + slotSuffix, section -> {
            section.field("Name", name);
            section.list("Lore", "<empty>", lore);
        });
    }

    private static void appendTopic(
            @NotNull DebugBuilder report,
            @NotNull Identifier topicId,
            @Nullable TopicResolver resolver
    ) {
        String key = topicId.getNamespace().equals(BazaarUtils.MOD_ID) ? topicId.getPath() : topicId.toString();
        if (resolver == null) {
            report.field("Topic Unavailable (pre-init)", key);
            return;
        }

        try {
            resolver.resolve(topicId).ifPresentOrElse(
                    report::embed,
                    () -> report.field("Unknown Topic", key)
            );
        } catch (Exception exception) {
            LOG.warn("Failed to attach debug dump '{}' to error report", key, exception);
            report.field("Attach Failed (" + key + ")", Describable.formatThrowable(exception));
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    @FunctionalInterface
    public interface TopicResolver {
        @NotNull Optional<DebugDocument> resolve(@NotNull Identifier topicId);

        default @NotNull List<Identifier> baselineTopics() {
            return List.of();
        }
    }

    private sealed interface Entry {
        record Field(@NotNull String name, @Nullable Object value) implements Entry {}

        record ItemSnapshot(@NotNull String label, int slotIndex, @Nullable ItemStack copy) implements Entry {}

        record Topic(@NotNull Identifier topicId) implements Entry {}
    }
}
