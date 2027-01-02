package com.github.mkram17.bazaarutils.utils.io;

import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * {@link FileIO} implementation for Markdown documents and fenced code blocks.
 */
@NullMarked
public final class MarkdownIO implements FileIO {
    public static final MarkdownIO INSTANCE = new MarkdownIO();

    private MarkdownIO() {}

    @Override
    public FileIO.Format format() {
        return FileIO.Format.MARKDOWN;
    }

    /** Wraps {@code body} inside a Markdown fenced block tagged with {@code language}, escaping embedded triple backticks. */
    public static String fence(FileIO.Format language, String body) {
        return "```" + language.fenceLanguage() + "\n" + body.replace("```", "``\u200B`") + "\n```";
    }

    public void writeFencedAtomic(
            Path path,
            FileIO.Format language,
            String body
    ) throws IOException {
        writeAtomic(path, fence(language, body));
    }

    /** Creates an {@link AsyncWriter} for raw Markdown documents backed by {@link #INSTANCE}. */
    public static AsyncWriter<String> asyncWriter(
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(Optional::of, onWriteSuccess, onWriteFailure);
    }

    /** Creates an {@link AsyncWriter} for fenced Markdown documents backed by {@link #INSTANCE}. */
    public static AsyncWriter<String> asyncFencedWriter(
            FileIO.Format language,
            Duration debounce,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return INSTANCE.asyncWriter(body -> Optional.of(fence(language, body)), debounce, onWriteSuccess, onWriteFailure);
    }
}
