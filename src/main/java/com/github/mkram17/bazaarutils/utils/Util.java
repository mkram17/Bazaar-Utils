package com.github.mkram17.bazaarutils.utils;

import com.google.common.math.DoubleMath;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.regex.Pattern;

@NullMarked
public final class Util {
    private static final Pattern FORMAT_CODE_PATTERN = Pattern.compile("§.");

    private Util() {}

    public static boolean genericIsSimilarValue(double value1, double value2, double tolerance) {
        return DoubleMath.fuzzyEquals(value1, value2, tolerance);
    }

    public static String stripFormatCodes(String text) {
        return FORMAT_CODE_PATTERN.matcher(text).replaceAll("");
    }

    public static String removeFormatting(String s) {
        return stripFormatCodes(s).replace(",", "").trim();
    }

    public static String extractTextAfterWord(@Nullable String text, @Nullable String word) {
        if (text == null || word == null || text.isEmpty() || word.isEmpty()) return "";

        int wordIndex = text.indexOf(word);
        if (wordIndex == -1) {
            return ""; // Word not found
        }

        int startIndex = wordIndex + word.length();
        if (startIndex >= text.length()) {
            return ""; // Word is at the end of the text
        }

        while (startIndex < text.length() && Character.isWhitespace(text.charAt(startIndex))) {
            startIndex++;
        }

        if (startIndex >= text.length()) {
            return ""; // No non-space characters after the word
        }

        int endIndex = startIndex;
        while (endIndex < text.length() && !Character.isWhitespace(text.charAt(endIndex))) {
            endIndex++;
        }

        return removeFormatting(text.substring(startIndex, endIndex));
    }

    public static String getPrettyString(double num) {
        return String.format(Locale.US, "%,.1f", num);
    }
}
