package com.github.mkram17.bazaarutils.utils.bazaar.market;

import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.codecs.EnumCodec;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hypixel 1-decimal {@code k/M/B} magnitude scales, strict shorthand parsing, and formatting.
 */
public enum AbbreviationScale {
    THOUSAND('k', 1_000L, 100L),
    MILLION('M', 1_000_000L, 100_000L),
    BILLION('B', 1_000_000_000L, 100_000_000L);

    public static final Codec<AbbreviationScale> CODEC = EnumCodec.of(AbbreviationScale.class);

    private static final Pattern NUMBER_PATTERN = Pattern.compile("^(?<number>\\d[\\d,]*(?:\\.\\d+)?|\\.\\d+)(?<suffix>[kKmMbB])?$");

    private final char suffix;
    private final long divisor;
    private final long step;

    AbbreviationScale(char suffix, long divisor, long step) {
        this.suffix = suffix;
        this.divisor = divisor;
        this.step = step;
    }

    public char suffix() {
        return suffix;
    }

    public long divisor() {
        return divisor;
    }

    public long step() {
        return step;
    }

    public long halfStep() {
        return step / 2L;
    }

    public static @Nullable AbbreviationScale fromSuffix(@Nullable String token) {
        if (token == null || token.isEmpty()) return null;

        return switch (Character.toLowerCase(token.charAt(token.length() - 1))) {
            case 'k' -> THOUSAND;
            case 'm' -> MILLION;
            case 'b' -> BILLION;
            default -> null;
        };
    }

    public static @NotNull AbbreviationScale forMagnitude(double value) {
        if (value >= BILLION.divisor) return BILLION;
        if (value >= MILLION.divisor) return MILLION;
        return THOUSAND;
    }

    /**
     * Strictly parses a non-negative, optionally comma-grouped and {@code k/M/B}-suffixed number.
     *
     * @throws NumberFormatException if {@code input} is blank, negative, or contains stray characters
     */
    public static double parseDouble(@NotNull String input) {
        String cleaned = Util.stripFormatCodes(input).trim();
        Matcher matcher = NUMBER_PATTERN.matcher(cleaned);
        if (!matcher.matches()) {
            throw new NumberFormatException("Invalid Hypixel numeric token: '" + input + "'");
        }

        double base = Double.parseDouble(matcher.group("number").replace(",", ""));
        String suffix = matcher.group("suffix");
        AbbreviationScale scale = fromSuffix(suffix);

        return scale != null ? base * scale.divisor : base;
    }

    /** Parses a non-negative, optionally {@code k/M/B}-suffixed count into an {@code int}, clamping at {@link Integer#MAX_VALUE}. */
    public static int parseInt(@NotNull String input) {
        return (int) Math.clamp(Math.round(parseDouble(input)), 0L, Integer.MAX_VALUE);
    }

    /** Formats {@code exactValue} using Hypixel's 1-decimal {@code k/M/B} wire rule at or above {@code threshold}. */
    public static @NotNull String format(double exactValue, double threshold) {
        if (exactValue < threshold) {
            return Long.toString(Math.round(exactValue));
        }

        AbbreviationScale scale = forMagnitude(exactValue);
        long scaledTenths = Math.round((exactValue * 10.0) / scale.divisor);
        long whole = scaledTenths / 10L;
        long tenths = scaledTenths % 10L;

        if (whole >= 1000L && scale != BILLION) {
            scale = values()[scale.ordinal() + 1];
            scaledTenths = Math.round((exactValue * 10.0) / scale.divisor);
            whole = scaledTenths / 10L;
            tenths = scaledTenths % 10L;
        }

        return tenths == 0L
                ? whole + String.valueOf(scale.suffix)
                : whole + "." + tenths + scale.suffix;
    }

    /** Formats {@code exactValue} with fixed decimal places and an explicit minimum scale (e.g. {@code "15.00B"}, {@code "0.50M"}). */
    public static @NotNull String formatFixed(double exactValue, int decimals, @NotNull AbbreviationScale minScale) {
        if (!Double.isFinite(exactValue)) return Double.toString(exactValue);

        AbbreviationScale scale = forMagnitude(exactValue);
        if (scale.ordinal() < minScale.ordinal()) {
            scale = minScale;
        }

        BigDecimal rounded = BigDecimal.valueOf(exactValue / scale.divisor)
                .setScale(decimals, RoundingMode.HALF_UP);
        if (rounded.compareTo(BigDecimal.valueOf(1000)) >= 0 && scale != BILLION) {
            scale = values()[scale.ordinal() + 1];
            rounded = BigDecimal.valueOf(exactValue / scale.divisor)
                    .setScale(decimals, RoundingMode.HALF_UP);
        }

        return rounded.toPlainString() + scale.suffix;
    }
}
