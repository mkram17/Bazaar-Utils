package com.github.mkram17.bazaarutils.core;

import com.github.mkram17.bazaarutils.utils.FabricEnvironment;

import org.apache.commons.lang3.Strings;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;

@NullMarked
@FunctionalInterface
public interface Describable {
    /** Short, human-readable domain summary used by logs and debug dumps. */
    String describe();

    /** Lazy {@link Describable} wrapper around {@link #formatPrice(double)} for logger and dump arguments. */
    static Describable price(double price) {
        return () -> formatPrice(price);
    }

    /** Lazy {@link Describable} wrapper around {@link FabricEnvironment#sanitizePath(Path)} for logs and dumps. */
    static Describable path(@Nullable Path path) {
        return () -> FabricEnvironment.sanitizePath(path);
    }

    /** Formats a throwable concisely as {@code SimpleName: message} (falling back to {@code "no message"}). */
    static String formatThrowable(Throwable throwable) {
        return throwable.getClass().getSimpleName() + ": "
                + Objects.requireNonNullElse(throwable.getMessage(), "no message");
    }

    /** Formats a coin price using {@code Locale.US} {@code #,##0.#} (strips trailing {@code .0}, keeps up to 1 decimal). */
    static String formatPrice(double price) {
        if (!Double.isFinite(price)) return Double.toString(price);

        String formatted = Strings.CS.removeEnd(
                String.format(Locale.US, "%,.1f", price == 0.0 ? 0.0 : price),
                ".0"
        );

        return "-0".equals(formatted) ? "0" : formatted;
    }
}
