package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Non-generic registration contract linking a {@link DebugDumpTopic} to an imperative
 * {@link DebugBuilder} writer or keyed screen snapshot source.
 */
public sealed interface DebugDumpEntry permits DebugDumpEntry.Live, DebugDumpEntry.KeyedScreen {
    @NotNull DebugDumpTopic topic();

    record Live(
            @NotNull DebugDumpTopic topic,
            @NotNull Consumer<DebugBuilder> writer
    ) implements DebugDumpEntry {
        @Override
        public String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }

    record KeyedScreen<S extends DebugScreenSnapshot>(
            @NotNull DebugDumpTopic topic,
            @NotNull BoundedHistory.KeyedView<String, S> history,
            @NotNull Supplier<Optional<S>> activeSnapshot
    ) implements DebugDumpEntry {
        @Override
        public String toString() {
            return "DebugDumpEntry[" + topic.key() + "]";
        }
    }
}
