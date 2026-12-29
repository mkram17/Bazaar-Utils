package com.github.mkram17.bazaarutils.utils.io;

import org.jetbrains.annotations.NotNull;

/**
 * {@link FileIO} implementation and low-level indentation formatting helpers for YAML documents.
 */
public final class YamlIO implements FileIO {
    public static final @NotNull YamlIO INSTANCE = new YamlIO();

    private static final @NotNull String INDENT_UNIT = "  ";

    private YamlIO() {}

    @Override
    public @NotNull FileIO.Format format() {
        return FileIO.Format.YAML;
    }

    public static @NotNull StringBuilder beginHeader(@NotNull String title) {
        return new StringBuilder("# ").append(title);
    }

    public static void appendLine(@NotNull StringBuilder out, int depth, @NotNull String line) {
        out.append('\n').append(INDENT_UNIT.repeat(depth)).append(line);
    }

    public static void appendKeyValue(
            @NotNull StringBuilder out,
            int depth,
            @NotNull String key,
            @NotNull String value
    ) {
        appendLine(out, depth, key + ": " + value);
    }

    public static void appendSectionHeader(@NotNull StringBuilder out, int depth, @NotNull String title) {
        appendLine(out, depth, title + ":");
    }

    public static void appendListItem(@NotNull StringBuilder out, int depth, @NotNull String value) {
        appendLine(out, depth, "- " + value);
    }
}
