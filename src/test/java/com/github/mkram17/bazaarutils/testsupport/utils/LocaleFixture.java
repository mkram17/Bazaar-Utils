package com.github.mkram17.bazaarutils.testsupport.utils;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** Auto-closing guard for temporarily overriding {@link Locale#getDefault()} in locale-invariance tests. */
public final class LocaleFixture implements AutoCloseable {
    private final @NotNull Locale previous;
    private boolean closed;

    private LocaleFixture(@NotNull Locale target) {
        this.previous = Locale.getDefault();
        Locale.setDefault(target);
    }

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull LocaleFixture using(@NotNull Locale locale) {
        return new LocaleFixture(locale);
    }

    public static @NotNull LocaleFixture usingTag(@Nullable String languageTag) {
        return new LocaleFixture(languageTag == null || languageTag.isEmpty()
                ? Locale.ROOT
                : Locale.forLanguageTag(languageTag));
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        Locale.setDefault(previous);
    }
}
