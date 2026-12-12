package com.github.mkram17.bazaarutils.utils.bazaar.market.tax;

import com.github.mkram17.bazaarutils.utils.Describable;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

/**
 * Percentage-denominated Bazaar tax rate (e.g. {@code 1.25} representing {@code 1.25%}).
 */
public record TaxRate(double percent) implements Describable {
    public static final Codec<TaxRate> CODEC = Codec.DOUBLE.xmap(TaxRate::ofPercent, TaxRate::percent);

    public TaxRate {
        if (!Double.isFinite(percent) || percent < 0.0 || percent >= 100.0) {
            throw new IllegalArgumentException("Tax rate percent must be finite and in [0, 100): " + percent);
        }
    }

    public static @NotNull TaxRate ofPercent(double percent) {
        return new TaxRate(percent);
    }

    /** Tax expressed as a multiplicative fraction ({@code percent / 100.0}). */
    public double fraction() {
        return percent / 100.0;
    }

    /** Post-tax multiplier retained after tax ({@code 1.0 - fraction()}). */
    public double netMultiplier() {
        return 1.0 - fraction();
    }

    /** Net coins retained after deducting this tax from {@code grossCoins}. */
    public double applyTo(double grossCoins) {
        return grossCoins * netMultiplier();
    }

    /** Pre-tax gross coins recovered from post-tax {@code netCoins}. */
    public double reverseGross(double netCoins) {
        return netCoins / netMultiplier();
    }

    /** Returns this tax rate scaled by {@code factor} (e.g. {@code 4.0} or {@code 0.25} for Quad Taxes). */
    public @NotNull TaxRate scaled(double factor) {
        return new TaxRate(percent * factor);
    }

    public boolean matches(@NotNull TaxRate other, double tolerancePercent) {
        return Math.abs(percent - other.percent) < tolerancePercent;
    }

    /** Compact US-locale percentage display (e.g. {@code "1.25%"}). */
    public @NotNull String format() {
        return String.format(Locale.US, "%.4g%%", percent);
    }

    @Override
    public @NotNull String describe() {
        return format();
    }
}
