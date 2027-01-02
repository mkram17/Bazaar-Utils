package com.github.mkram17.bazaarutils.utils;

import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Generic decimal magnitude scales ({@code k/M/B}) with suffix lookup and compact/fixed-decimal
 * formatting.
 */
@NullMarked
@GenerateCodec
public enum NumberScale {
    THOUSAND('k', 1_000L),
    MILLION('M', 1_000_000L),
    BILLION('B', 1_000_000_000L);

    private static final BigDecimal ROLLOVER_LIMIT = BigDecimal.valueOf(1_000L);

    private final char suffix;
    private final long divisor;

    NumberScale(char suffix, long divisor) {
        this.suffix = suffix;
        this.divisor = divisor;
    }

    public char suffix() {
        return suffix;
    }

    public char lowerSuffix() {
        return Character.toLowerCase(suffix);
    }

    public long divisor() {
        return divisor;
    }

    public @Nullable NumberScale next() {
        return switch (this) {
            case THOUSAND -> MILLION;
            case MILLION -> BILLION;
            case BILLION -> null;
        };
    }

    public NumberScale atLeast(NumberScale min) {
        return compareTo(min) < 0 ? min : this;
    }

    public static @Nullable NumberScale fromSuffix(@Nullable String token) {
        if (token == null || token.isEmpty()) return null;

        return switch (Character.toLowerCase(token.charAt(token.length() - 1))) {
            case 'k' -> THOUSAND;
            case 'm' -> MILLION;
            case 'b' -> BILLION;
            default -> null;
        };
    }

    public static NumberScale forMagnitude(double value) {
        double magnitude = Math.abs(value);
        if (magnitude >= BILLION.divisor) return BILLION;
        if (magnitude >= MILLION.divisor) return MILLION;

        return THOUSAND;
    }

    /**
     * Formats {@code count} as an integer-truncated lowercase {@code k/m/b} label when at or above
     * {@link #THOUSAND} in magnitude, or its exact decimal string below that threshold
     * (e.g. {@code 1_500 -> "1k"}, {@code -1_500 -> "-1k"}).
     */
    public static String formatCompact(long count) {
        if (count == Long.MIN_VALUE) {
            return Long.toString(count / BILLION.divisor) + BILLION.lowerSuffix();
        }

        long magnitude = Math.abs(count);
        if (magnitude < THOUSAND.divisor) return Long.toString(count);

        NumberScale scale = forMagnitude(magnitude);

        return Long.toString(count / scale.divisor) + scale.lowerSuffix();
    }

    /**
     * Formats {@code exactValue} with fixed decimal places and an explicit minimum scale
     * (e.g. {@code "15.00B"}, {@code "0.50M"}, {@code "-1.00M"}).
     */
    public static String formatFixed(double exactValue, int decimals, NumberScale minScale) {
        if (!Double.isFinite(exactValue)) return Double.toString(exactValue);

        NumberScale scale = forMagnitude(exactValue).atLeast(minScale);
        BigDecimal rounded = scaledDecimal(exactValue, scale, decimals);

        NumberScale promoted = scale.next();
        if (promoted != null && rounded.abs().compareTo(ROLLOVER_LIMIT) >= 0) {
            scale = promoted;
            rounded = scaledDecimal(exactValue, scale, decimals);
        }

        return rounded.toPlainString() + scale.suffix;
    }

    private static BigDecimal scaledDecimal(double exactValue, NumberScale scale, int decimals) {
        return BigDecimal.valueOf(exactValue / scale.divisor).setScale(decimals, RoundingMode.HALF_UP);
    }
}
