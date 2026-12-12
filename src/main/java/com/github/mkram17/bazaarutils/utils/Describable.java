package com.github.mkram17.bazaarutils.utils;

import org.apache.commons.lang3.Strings;
import org.jetbrains.annotations.NotNull;

import java.util.Locale;

@FunctionalInterface
public interface Describable {
    /** Short, human-readable domain summary used by logs and debug dumps. */
    @NotNull String describe();

    /** Lazy {@link Describable} wrapper around {@link #formatPrice(double)} for logger and dump arguments. */
    static @NotNull Describable price(double price) {
        return () -> formatPrice(price);
    }

    /** Formats a coin price using {@code Locale.US} {@code #,##0.#} (strips trailing {@code .0}, keeps up to 1 decimal). */
    static @NotNull String formatPrice(double price) {
        if (!Double.isFinite(price)) return Double.toString(price);

        String formatted = Strings.CS.removeEnd(
                String.format(Locale.US, "%,.1f", price == 0.0 ? 0.0 : price),
                ".0"
        );

        return "-0".equals(formatted) ? "0" : formatted;
    }
}
