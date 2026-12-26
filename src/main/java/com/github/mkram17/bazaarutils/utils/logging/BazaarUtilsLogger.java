package com.github.mkram17.bazaarutils.utils.logging;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public sealed interface BazaarUtilsLogger permits DefaultBazaarUtilsLogger {
    String DEBUG_LOG_PROPERTY = "bazaarutils.debug.log";

    static @NotNull BazaarUtilsLogger root() {
        return DefaultBazaarUtilsLogger.ROOT;
    }

    static @NotNull BazaarUtilsLogger of(@NotNull Class<?> owner) {
        return DefaultBazaarUtilsLogger.ROOT.child(owner.getSimpleName());
    }

    static @NotNull BazaarUtilsLogger of(@NotNull String scope) {
        return DefaultBazaarUtilsLogger.ROOT.child(scope);
    }

    static @NotNull Set<PromotedLogLevel> getPromotedLevels() {
        return DefaultBazaarUtilsLogger.getPromotedLevels();
    }

    @NotNull BazaarUtilsLogger child(@NotNull String scope);

    @NotNull BazaarUtilsLogger child(@NotNull String scope, @NotNull BooleanSupplier extraPromotion);

    boolean isTraceEnabled();

    boolean isDebugEnabled();

    boolean isInfoEnabled();

    boolean isWarnEnabled();

    boolean isErrorEnabled();

    // ── trace ────────────────────────────────────────────────────────────────

    void trace(@NotNull String message);

    void trace(@NotNull String message, @Nullable Throwable throwable);

    void trace(@NotNull String format, @NotNull Object... args);

    void trace(@NotNull Supplier<String> message);

    void trace(@NotNull Supplier<String> message, @Nullable Throwable throwable);

    // ── debug ────────────────────────────────────────────────────────────────

    void debug(@NotNull String message);

    void debug(@NotNull String message, @Nullable Throwable throwable);

    void debug(@NotNull String format, @NotNull Object... args);

    void debug(@NotNull Supplier<String> message);

    void debug(@NotNull Supplier<String> message, @Nullable Throwable throwable);

    // ── info ─────────────────────────────────────────────────────────────────

    void info(@NotNull String message);

    void info(@NotNull String message, @Nullable Throwable throwable);

    void info(@NotNull String format, @NotNull Object... args);

    void info(@NotNull Supplier<String> message);

    void info(@NotNull Supplier<String> message, @Nullable Throwable throwable);

    // ── warn ─────────────────────────────────────────────────────────────────

    void warn(@NotNull String message);

    void warn(@NotNull String message, @Nullable Throwable throwable);

    void warn(@NotNull String format, @NotNull Object... args);

    void warn(@NotNull Supplier<String> message);

    void warn(@NotNull Supplier<String> message, @Nullable Throwable throwable);

    // ── error ────────────────────────────────────────────────────────────────

    void error(@NotNull String message);

    void error(@NotNull String message, @Nullable Throwable throwable);

    void error(@NotNull String format, @NotNull Object... args);

    void error(@NotNull Supplier<String> message);

    void error(@NotNull Supplier<String> message, @Nullable Throwable throwable);

    // ── deduplicated / throttled warnings ────────────────────────────────────

    void warnOnce(@NotNull String key, @NotNull String message);

    void warnOnce(@NotNull String key, @NotNull String message, @Nullable Throwable throwable);

    void warnOnce(@NotNull String key, @NotNull String format, @NotNull Object... args);

    void warnOnce(@NotNull String key, @NotNull Supplier<String> message);

    void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message);

    void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message, @Nullable Throwable throwable);

    void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String format, @NotNull Object... args);

    void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull Supplier<String> message);
}
