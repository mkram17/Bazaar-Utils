package com.github.mkram17.bazaarutils.utils.io;

import org.jspecify.annotations.NullMarked;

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

    public static StringBuilder beginHeader(String title) {
        return new StringBuilder("# ").append(title);
    }

    public static void appendLine(StringBuilder out, int depth, String line) {
        out.append('\n').append(INDENT_UNIT.repeat(depth)).append(line);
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
