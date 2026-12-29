package com.github.mkram17.bazaarutils.utils.io;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.file.Path;

/**
 * {@link FileIO} implementation for Markdown documents and fenced code blocks.
 */
public final class MarkdownIO implements FileIO {
    public static final @NotNull MarkdownIO INSTANCE = new MarkdownIO();

    private MarkdownIO() {}

    @Override
    public @NotNull FileIO.Format format() {
        return FileIO.Format.MARKDOWN;
    }

    /** Wraps {@code body} inside a Markdown fenced block tagged with {@code language}, escaping embedded triple backticks. */
    public static @NotNull String fence(@NotNull FileIO.Format language, @NotNull String body) {
        return "```" + language.fenceLanguage() + "\n" + body.replace("```", "``\u200B`") + "\n```";
    }

    public void writeFencedAtomic(
            @NotNull Path path,
            @NotNull FileIO.Format language,
            @NotNull String body
    ) throws IOException {
        writeAtomic(path, fence(language, body));
    }
}
