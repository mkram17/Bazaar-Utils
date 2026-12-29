package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Non-generic registration contract linking a {@link DebugDumpTopic} to a {@link Debuggable} /
 * {@link Contextual} writer or keyed screen snapshot source, with composable {@code with*} modifiers.
 */
public sealed interface DebugDumpEntry permits DebugDumpEntry.Live, DebugDumpEntry.KeyedScreen {
    @NotNull DebugDumpTopic topic();

    @NotNull String title();

    boolean includedInErrorReports();

    @NotNull DebugDumpEntry withTitle(@NotNull String title);

    default @NotNull DebugDumpEntry withSubtitle(@NotNull String subtitle) {
        return subtitle.isBlank() ? this : withTitle(title() + " " + subtitle);
    }

    @NotNull DebugDumpEntry includeInErrorReports(boolean include);

    default @NotNull DebugDumpEntry includeInErrorReports() {
        return includeInErrorReports(true);
    }

    // ── Factories ─────────────────────────────────────────────────────────────

    static @NotNull Live live(@NotNull DebugDumpTopic topic, @NotNull Debuggable writer) {
        return new Live(topic, topic.documentTitle(), (out, ignoredContext) -> writer.writeDebug(out), false);
    }

    static @NotNull Live live(@NotNull DebugDumpTopic topic, @NotNull Contextual writer) {
        return new Live(topic, topic.documentTitle(), writer, false);
    }

    static <S extends Debuggable.ScreenSnapshot> @NotNull KeyedScreen<S> keyedScreen(
            @NotNull DebugDumpTopic topic,
            @NotNull BoundedHistory.KeyedView<String, S> history,
            @NotNull Supplier<Optional<S>> activeSnapshot
    ) {
        return new KeyedScreen<>(topic, topic.documentTitle(), history, activeSnapshot, null, false);
    }

    // ── Nested Contracts ──────────────────────────────────────────────────────

    /** Lookup context passed to {@link Contextual} writers without exposing static global state. */
    interface Context {
        @NotNull Optional<String> inspectCommand(@NotNull String screenId);

        @NotNull Context EMPTY = screenId -> Optional.empty();
    }

    /** Diagnostic writer variant requiring {@link Context} lookup access. */
    @FunctionalInterface
    interface Contextual {
        void writeDebug(@NotNull DebugBuilder out, @NotNull Context context);
    }

    /** Optional F9 JSON snapshot export metadata owned by a {@link KeyedScreen} entry. */
    record SnapshotExport<S extends Debuggable.ScreenSnapshot>(
            @NotNull ScreenMatcher<?> screenMatcher,
            @NotNull Codec<S> codec,
            @NotNull DebugToggle hotkeyToggle
    ) {}

    record Live(
            @NotNull DebugDumpTopic topic,
            @NotNull String title,
            @NotNull Contextual writer,
            boolean includedInErrorReports
    ) implements DebugDumpEntry {
        @Override
        public @NotNull Live withTitle(@NotNull String title) {
            return new Live(topic, title, writer, includedInErrorReports);
        }

        @Override
        public @NotNull Live withSubtitle(@NotNull String subtitle) {
            return subtitle.isBlank() ? this : withTitle(title + " " + subtitle);
        }

        @Override
        public @NotNull Live includeInErrorReports(boolean include) {
            return new Live(topic, title, writer, include);
        }

        @Override
        public @NotNull Live includeInErrorReports() {
            return includeInErrorReports(true);
        }

        @Override
        public @NotNull String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }

    record KeyedScreen<S extends Debuggable.ScreenSnapshot>(
            @NotNull DebugDumpTopic topic,
            @NotNull String title,
            @NotNull BoundedHistory.KeyedView<String, S> history,
            @NotNull Supplier<Optional<S>> activeSnapshot,
            @Nullable SnapshotExport<S> export,
            boolean includedInErrorReports
    ) implements DebugDumpEntry {
        @Override
        public @NotNull KeyedScreen<S> withTitle(@NotNull String title) {
            return new KeyedScreen<>(topic, title, history, activeSnapshot, export, includedInErrorReports);
        }

        @Override
        public @NotNull KeyedScreen<S> withSubtitle(@NotNull String subtitle) {
            return subtitle.isBlank() ? this : withTitle(title + " " + subtitle);
        }

        @Override
        public @NotNull KeyedScreen<S> includeInErrorReports(boolean include) {
            return new KeyedScreen<>(topic, title, history, activeSnapshot, export, include);
        }

        @Override
        public @NotNull KeyedScreen<S> includeInErrorReports() {
            return includeInErrorReports(true);
        }

        public @NotNull KeyedScreen<S> withSnapshotExport(
                @NotNull ScreenMatcher<?> screenMatcher,
                @NotNull Codec<S> codec,
                @NotNull DebugToggle hotkeyToggle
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
        public @NotNull String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }
}
