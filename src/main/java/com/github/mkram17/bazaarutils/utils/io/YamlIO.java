package com.github.mkram17.bazaarutils.utils.io;

import org.jspecify.annotations.NullMarked;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * {@link FileIO} implementation and low-level indentation formatting helpers for YAML documents.
 */
@NullMarked
public final class YamlIO implements FileIO {
    public static final YamlIO INSTANCE = new YamlIO();

    private static final String INDENT_UNIT = "  ";

    private YamlIO() {}

    @Override
    public FileIO.Format format() {
        return FileIO.Format.YAML;
    }

    /** Creates an {@link AsyncWriter} for YAML documents backed by {@link #INSTANCE}. */
    public static AsyncWriter<String> asyncWriter(
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(Optional::of, onWriteSuccess, onWriteFailure);
    }

    /** Creates an {@link AsyncWriter} for YAML documents with a custom debounce backed by {@link #INSTANCE}. */
    public static AsyncWriter<String> asyncWriter(
            Duration debounce,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(Optional::of, debounce, onWriteSuccess, onWriteFailure);
    }

    public static StringBuilder beginHeader(String title) {
        return new StringBuilder("# ").append(title);
    }

    public static void appendLine(StringBuilder out, int depth, String line) {
        out.append('\n').repeat(INDENT_UNIT, depth).append(line);
    }

    public static void appendKeyValue(
            StringBuilder out,
            int depth,
            String key,
            String value
    ) {
        appendLine(out, depth, key + ": " + value);
    }

    public static void appendSectionHeader(StringBuilder out, int depth, String title) {
        appendLine(out, depth, title + ":");
    }

    public static void appendListItem(StringBuilder out, int depth, String value) {
        appendLine(out, depth, "- " + value);
    }
}
