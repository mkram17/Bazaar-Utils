package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;

import com.mojang.serialization.Codec;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Non-generic registration contract linking a {@link DebugDumpTopic} to a {@link Debuggable} /
 * {@link Contextual} writer or keyed screen snapshot source, with composable {@code with*} modifiers.
 */
@NullMarked
public sealed interface DebugDumpEntry permits DebugDumpEntry.Live, DebugDumpEntry.KeyedScreen {
    DebugDumpTopic topic();

    String title();

    boolean includedInErrorReports();

    DebugDumpEntry withTitle(String title);

    default DebugDumpEntry withSubtitle(String subtitle) {
        return subtitle.isBlank() ? this : withTitle(title() + " " + subtitle);
    }

    DebugDumpEntry includeInErrorReports(boolean include);

    default DebugDumpEntry includeInErrorReports() {
        return includeInErrorReports(true);
    }

    // ── Factories ─────────────────────────────────────────────────────────────

    static Live live(DebugDumpTopic topic, Debuggable writer) {
        return new Live(topic, topic.documentTitle(), (out, ignoredContext) -> writer.writeDebug(out), false);
    }

    static Live live(DebugDumpTopic topic, Contextual writer) {
        return new Live(topic, topic.documentTitle(), writer, false);
    }

    static <S extends Debuggable.ScreenSnapshot> KeyedScreen<S> keyedScreen(
            DebugDumpTopic topic,
            BoundedHistory.KeyedView<String, S> history,
            Supplier<Optional<S>> activeSnapshot
    ) {
        return new KeyedScreen<>(topic, topic.documentTitle(), history, activeSnapshot, null, false);
    }

    // ── Nested Contracts ──────────────────────────────────────────────────────

    /** Lookup context passed to {@link Contextual} writers without exposing static global state. */
    interface Context {
        Optional<String> inspectCommand(String screenId);

        Context EMPTY = screenId -> Optional.empty();
    }

    /** Diagnostic writer variant requiring {@link Context} lookup access. */
    @FunctionalInterface
    interface Contextual {
        void writeDebug(DebugBuilder out, Context context);
    }

    /** Optional F9 JSON snapshot export metadata owned by a {@link KeyedScreen} entry. */
    record SnapshotExport<S extends Debuggable.ScreenSnapshot>(
            ScreenMatcher<?> screenMatcher,
            Codec<S> codec,
            DebugToggle hotkeyToggle
    ) {}

    record Live(
            DebugDumpTopic topic,
            String title,
            Contextual writer,
            boolean includedInErrorReports
    ) implements DebugDumpEntry {
        @Override
        public Live withTitle(String title) {
            return new Live(topic, title, writer, includedInErrorReports);
        }

        @Override
        public Live withSubtitle(String subtitle) {
            return subtitle.isBlank() ? this : withTitle(title + " " + subtitle);
        }

        @Override
        public Live includeInErrorReports(boolean include) {
            return new Live(topic, title, writer, include);
        }

        @Override
        public Live includeInErrorReports() {
            return includeInErrorReports(true);
        }

        @Override
        public String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }

    record KeyedScreen<S extends Debuggable.ScreenSnapshot>(
            DebugDumpTopic topic,
            String title,
            BoundedHistory.KeyedView<String, S> history,
            Supplier<Optional<S>> activeSnapshot,
            @Nullable SnapshotExport<S> export,
            boolean includedInErrorReports
    ) implements DebugDumpEntry {
        @Override
        public KeyedScreen<S> withTitle(String title) {
            return new KeyedScreen<>(topic, title, history, activeSnapshot, export, includedInErrorReports);
        }

        @Override
        public KeyedScreen<S> withSubtitle(String subtitle) {
            return subtitle.isBlank() ? this : withTitle(title + " " + subtitle);
        }

        @Override
        public KeyedScreen<S> includeInErrorReports(boolean include) {
            return new KeyedScreen<>(topic, title, history, activeSnapshot, export, include);
        }

        @Override
        public KeyedScreen<S> includeInErrorReports() {
            return includeInErrorReports(true);
        }

        public KeyedScreen<S> withSnapshotExport(
                ScreenMatcher<?> screenMatcher,
                Codec<S> codec,
                DebugToggle hotkeyToggle
        ) {
            return new KeyedScreen<>(
                    topic,
                    title,
                    history,
                    activeSnapshot,
                    new SnapshotExport<>(screenMatcher, codec, hotkeyToggle),
                    includedInErrorReports
            );
        }

        @Override
        public String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }
}
