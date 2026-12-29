package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.github.mkram17.bazaarutils.utils.NumberScale;
import com.github.mkram17.bazaarutils.utils.Util;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hypixel Bazaar 1-decimal {@code k/M/B} wire quantization, strict shorthand parsing, and formatting.
 */
public final class BazaarNumberFormat {
    private static final Pattern NUMBER_PATTERN = Pattern.compile("^(?<number>\\d[\\d,]*(?:\\.\\d+)?|\\.\\d+)(?<suffix>[kKmMbB])?$");
    private static final long ROLLOVER_TENTHS = 10_000L;

    private BazaarNumberFormat() {}

    /** One 0.1-unit wire quantization step at {@code scale} (e.g. {@code 100} for {@code k}). */
    public static long step(@NotNull NumberScale scale) {
        return scale.divisor() / 10L;
    }

    /** Half of one 0.1-unit wire quantization step at {@code scale} (e.g. {@code 50} for {@code k}). */
    public static long halfStep(@NotNull NumberScale scale) {
        return step(scale) / 2L;
    }

    /**
     * Parses a non-negative, optionally comma-grouped and {@code k/M/B}-suffixed number, returning
     * {@link OptionalDouble#empty()} if {@code input} is null, blank, negative, or malformed.
     */
    public static @NotNull OptionalDouble tryParseDouble(@Nullable String input) {
        if (input == null || input.isEmpty()) return OptionalDouble.empty();

        String cleaned = Util.stripFormatCodes(input).trim();
        Matcher matcher = NUMBER_PATTERN.matcher(cleaned);
        if (!matcher.matches()) return OptionalDouble.empty();

        double base = Double.parseDouble(matcher.group("number").replace(",", ""));
        NumberScale scale = NumberScale.fromSuffix(matcher.group("suffix"));
        return OptionalDouble.of(scale != null ? base * scale.divisor() : base);
    }

    /** Parses a non-negative, optionally {@code k/M/B}-suffixed count into an {@code int}, clamping at {@link Integer#MAX_VALUE}. */
    public static @NotNull OptionalInt tryParseInt(@Nullable String input) {
        OptionalDouble parsed = tryParseDouble(input);
        return parsed.isPresent()
                ? OptionalInt.of((int) Math.clamp(Math.round(parsed.getAsDouble()), 0L, Integer.MAX_VALUE))
                : OptionalInt.empty();
    }

    /**
     * Strictly parses a non-negative, optionally comma-grouped and {@code k/M/B}-suffixed number.
     *
     * @throws NumberFormatException if {@code input} is blank, negative, or contains stray characters
     */
    public static double parseDouble(@NotNull String input) {
        return tryParseDouble(input)
                .orElseThrow(() -> new NumberFormatException("Invalid Bazaar numeric token: '" + input + "'"));
    }

    /** Parses a non-negative, optionally {@code k/M/B}-suffixed count into an {@code int}, clamping at {@link Integer#MAX_VALUE}. */
    public static int parseInt(@NotNull String input) {
        return tryParseInt(input)
                .orElseThrow(() -> new NumberFormatException("Invalid Bazaar numeric token: '" + input + "'"));
    }

    /** Formats {@code exactValue} using Bazaar's 1-decimal {@code k/M/B} wire rule at or above {@code threshold}. */
    public static @NotNull String format(double exactValue, double threshold) {
        if (exactValue < threshold) {
            return Long.toString(Math.round(exactValue));
        }

        NumberScale scale = NumberScale.forMagnitude(exactValue);
        long scaledTenths = Math.round((exactValue * 10.0) / scale.divisor());

        NumberScale promoted = scale.next();
        if (promoted != null && scaledTenths >= ROLLOVER_TENTHS) {
            scale = promoted;
            scaledTenths = Math.round((exactValue * 10.0) / scale.divisor());
        }

        long whole = scaledTenths / 10L;
        long tenths = scaledTenths % 10L;
        return tenths == 0L
                ? Long.toString(whole) + scale.suffix()
                : whole + "." + tenths + scale.suffix();
    }
}
