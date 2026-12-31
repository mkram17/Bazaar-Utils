package com.github.mkram17.bazaarutils.utils.logging;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.KeyedThrottle;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class DefaultBazaarUtilsLogger implements BazaarUtilsLogger {
    private static final int MAX_DEDUP_KEYS = 512;

    private static final @NotNull Logger SLF4J_ROOT = LoggerFactory.getLogger("BazaarUtils");

    static final @NotNull DefaultBazaarUtilsLogger ROOT = new DefaultBazaarUtilsLogger(SLF4J_ROOT, "", DeveloperTools.IS_DEV, () -> false);

    @DeveloperTool
    public static final @NotNull DebugMultiSelect<PromotedLogLevel> PROMOTED_LEVELS = DeveloperTools.multiSelect(
            "observability/promote_logging_level",
            "Promotes selected BazaarUtils log levels to INFO.",
            PromotedLogLevel.values()
    );

    private final @NotNull Logger delegate;
    private final @NotNull String scope;
    private final boolean devEnvironment;
    private final @NotNull String prefix;
    private final @NotNull BooleanSupplier localPromotion;
    private final @NotNull Ticker ticker;
    private final @NotNull Cache<String, Boolean> seenOnceKeys = CacheBuilder.newBuilder()
            .maximumSize(MAX_DEDUP_KEYS)
            .build();
    private final @NotNull KeyedThrottle<String> throttle;

    DefaultBazaarUtilsLogger(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion) {
        this(delegate, scope, devEnvironment, localPromotion, Ticker.systemTicker());
    }

    DefaultBazaarUtilsLogger(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion,
            @NotNull LongSupplier nanoClock) {
        this(delegate, scope, devEnvironment, localPromotion, new Ticker() {
            @Override
            public long read() {
                return nanoClock.getAsLong();
            }
        });
    }

    DefaultBazaarUtilsLogger(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion,
            @NotNull Ticker ticker) {
        this.delegate = delegate;
        this.scope = scope.trim();
        this.devEnvironment = devEnvironment;
        this.prefix = buildPrefix(this.scope, devEnvironment);
        this.localPromotion = localPromotion;
        this.ticker = ticker;
        this.throttle = new KeyedThrottle<>(MAX_DEDUP_KEYS, ticker);
    }

    static @NotNull Set<PromotedLogLevel> getPromotedLevels() {
        return Set.copyOf(PROMOTED_LEVELS.get());
    }

    @Override
    public @NotNull BazaarUtilsLogger child(@NotNull String scope) {
        return child(scope, () -> false);
    }

    @Override
    public @NotNull BazaarUtilsLogger child(@NotNull String scope, @NotNull BooleanSupplier extraPromotion) {
        String normalized = scope.trim();
        String mergedScope = normalized.isEmpty()
                ? this.scope
                : (this.scope.isEmpty() ? normalized : this.scope + "/" + normalized);

        BooleanSupplier mergedPromotion = () -> this.localPromotion.getAsBoolean() || extraPromotion.getAsBoolean();

        return new DefaultBazaarUtilsLogger(delegate, mergedScope, devEnvironment, mergedPromotion, ticker);
    }

    @Override
    public boolean isTraceEnabled() {
        return isLevelEnabled(LogLevel.TRACE);
    }

    @Override
    public boolean isDebugEnabled() {
        return isLevelEnabled(LogLevel.DEBUG);
    }

    @Override
    public boolean isInfoEnabled() {
        return isLevelEnabled(LogLevel.INFO);
    }

    @Override
    public boolean isWarnEnabled() {
        return isLevelEnabled(LogLevel.WARN);
    }

    @Override
    public boolean isErrorEnabled() {
        return isLevelEnabled(LogLevel.ERROR);
    }

    // ── trace ────────────────────────────────────────────────────────────────

    @Override
    public void trace(@NotNull String message) {
        log(LogLevel.TRACE, message);
    }

    @Override
    public void trace(@NotNull String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.TRACE, message, throwable);
    }

    @Override
    public void trace(@NotNull String format, @Nullable Object @NotNull ... args) {
        logFormatted(LogLevel.TRACE, format, args);
    }

    @Override
    public void trace(@NotNull Supplier<String> message) {
        logLazy(LogLevel.TRACE, message, null);
    }

    @Override
    public void trace(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.TRACE, message, throwable);
    }

    // ── debug ────────────────────────────────────────────────────────────────

    @Override
    public void debug(@NotNull String message) {
        log(LogLevel.DEBUG, message);
    }

    @Override
    public void debug(@NotNull String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.DEBUG, message, throwable);
    }

    @Override
    public void debug(@NotNull String format, @Nullable Object @NotNull ... args) {
        logFormatted(LogLevel.DEBUG, format, args);
    }

    @Override
    public void debug(@NotNull Supplier<String> message) {
        logLazy(LogLevel.DEBUG, message, null);
    }

    @Override
    public void debug(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.DEBUG, message, throwable);
    }

    // ── info ─────────────────────────────────────────────────────────────────

    @Override
    public void info(@NotNull String message) {
        log(LogLevel.INFO, message);
    }

    @Override
    public void info(@NotNull String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.INFO, message, throwable);
    }

    @Override
    public void info(@NotNull String format, @Nullable Object @NotNull ... args) {
        logFormatted(LogLevel.INFO, format, args);
    }

    @Override
    public void info(@NotNull Supplier<String> message) {
        logLazy(LogLevel.INFO, message, null);
    }

    @Override
    public void info(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.INFO, message, throwable);
    }

    // ── warn ─────────────────────────────────────────────────────────────────

    @Override
    public void warn(@NotNull String message) {
        log(LogLevel.WARN, message);
    }

    @Override
    public void warn(@NotNull String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.WARN, message, throwable);
    }

    @Override
    public void warn(@NotNull String format, @Nullable Object @NotNull ... args) {
        logFormatted(LogLevel.WARN, format, args);
    }

    @Override
    public void warn(@NotNull Supplier<String> message) {
        logLazy(LogLevel.WARN, message, null);
    }

    @Override
    public void warn(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.WARN, message, throwable);
    }

    // ── error ────────────────────────────────────────────────────────────────

    @Override
    public void error(@NotNull String message) {
        log(LogLevel.ERROR, message);
    }

    @Override
    public void error(@NotNull String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.ERROR, message, throwable);
    }

    @Override
    public void error(@NotNull String format, @Nullable Object @NotNull ... args) {
        logFormatted(LogLevel.ERROR, format, args);
    }

    @Override
    public void error(@NotNull Supplier<String> message) {
        logLazy(LogLevel.ERROR, message, null);
    }

    @Override
    public void error(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.ERROR, message, throwable);
    }

    // ── warnOnce ─────────────────────────────────────────────────────────────

    @Override
    public void warnOnce(@NotNull String key, @NotNull String message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", message));
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull String message, @Nullable Throwable throwable) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", message), throwable);
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull String format, @Nullable Object @NotNull ... args) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emitFormatted(delegate, formatMessage("", format), args);
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull Supplier<String> message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", safeGet(message)));
        }
    }

    // ── warnThrottled ────────────────────────────────────────────────────────

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(message)));
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message, @Nullable Throwable throwable) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(message)), throwable);
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String format, @Nullable Object @NotNull ... args) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emitFormatted(delegate, formatMessage("", allowed.annotate(format)), args);
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull Supplier<String> message) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(safeGet(message))));
        }
    }

    // ── Unified Dispatch ─────────────────────────────────────────────────────

    private boolean isLevelEnabled(@NotNull LogLevel level) {
        return level.isNativeEnabled(delegate) || (isPromoted(level) && delegate.isInfoEnabled());
    }

    private void log(@NotNull LogLevel level, @NotNull String message) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emit(delegate, formatMessage(level.promotionTag(), message));
        } else if (level.isNativeEnabled(delegate)) {
            level.emit(delegate, formatMessage("", message));
        }
    }

    private void logWithThrowable(@NotNull LogLevel level, @NotNull String message, @Nullable Throwable throwable) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emit(delegate, formatMessage(level.promotionTag(), message), throwable);
        } else if (level.isNativeEnabled(delegate)) {
            level.emit(delegate, formatMessage("", message), throwable);
        }
    }

    private void logFormatted(@NotNull LogLevel level, @NotNull String format, @Nullable Object @NotNull [] args) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emitFormatted(delegate, formatMessage(level.promotionTag(), format), args);
        } else if (level.isNativeEnabled(delegate)) {
            level.emitFormatted(delegate, formatMessage("", format), args);
        }
    }

    private void logLazy(@NotNull LogLevel level, @NotNull Supplier<String> message, @Nullable Throwable throwable) {
        boolean promoted = isPromoted(level) && delegate.isInfoEnabled();
        if (!promoted && !level.isNativeEnabled(delegate)) {
            return;
        }

        String text = safeGet(message);
        LogLevel target = promoted ? LogLevel.INFO : level;
        String tag = promoted ? level.promotionTag() : "";
        if (throwable != null) {
            target.emit(delegate, formatMessage(tag, text), throwable);
        } else {
            target.emit(delegate, formatMessage(tag, text));
        }
    }

    private boolean isPromoted(@NotNull LogLevel level) {
        PromotedLogLevel promotable = level.promotableAs();
        if (promotable == null) return false;

        return Boolean.getBoolean(DEBUG_LOG_PROPERTY)
                || promotable.isPromoted(PROMOTED_LEVELS)
                || localPromotion.getAsBoolean();
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    private @NotNull String formatMessage(@NotNull String levelTag, @NotNull String body) {
        return prefix + levelTag + body;
    }

    private static @NotNull String safeGet(@NotNull Supplier<String> supplier) {
        return Objects.toString(supplier.get(), "<null>");
    }

    private static @Nullable Object @NotNull [] normalizeArgs(@Nullable Object @NotNull [] args) {
        Object[] normalized = new Object[args.length];
        for (int i = 0; i < args.length; i++) {
            Object arg = args[i];
            if (i == args.length - 1 && arg instanceof Throwable) {
                normalized[i] = arg;
            } else {
                normalized[i] = normalizeArg(arg);
            }
        }
        return normalized;
    }

    static @Nullable Object normalizeArg(@Nullable Object arg) {
        return switch (arg) {
            case null -> null;
            case Supplier<?> supplier -> normalizeArg(supplier.get());
            case Describable describable -> describable.describe();
            case StringRepresentable representable -> representable.getSerializedName();
            case Path path -> FabricEnvironment.sanitizePath(path);
            case Throwable throwable -> Describable.formatThrowable(throwable);
            case Instant instant -> TimeUtil.formatLocalTime(instant.toEpochMilli());
            case Component component -> Util.stripFormatCodes(component.getString());
            case Optional<?> optional -> optional.map(DefaultBazaarUtilsLogger::normalizeArg).orElse("<empty>");
            default -> arg;
        };
    }

    private boolean tryAcquireOnce(@NotNull String key) {
        if (seenOnceKeys.getIfPresent(key) != null) return false;
        return seenOnceKeys.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    private static @NotNull String buildPrefix(@NotNull String scope, boolean devEnvironment) {
        if (scope.isEmpty()) {
            return devEnvironment ? "" : "[BazaarUtils] ";
        }
        return devEnvironment ? "<" + scope + "> " : "[BazaarUtils/" + scope + "] ";
    }

    // ── Behavioral Log Level ─────────────────────────────────────────────────

    @FunctionalInterface
    private interface TriConsumer<A, B, C> {
        void accept(@NotNull A first, @NotNull B second, C third);
    }

    private enum LogLevel {
        TRACE(PromotedLogLevel.TRACE, Logger::isTraceEnabled, Logger::trace, Logger::trace, Logger::trace),
        DEBUG(PromotedLogLevel.DEBUG, Logger::isDebugEnabled, Logger::debug, Logger::debug, Logger::debug),
        INFO(null, Logger::isInfoEnabled, Logger::info, Logger::info, Logger::info),
        WARN(null, Logger::isWarnEnabled, Logger::warn, Logger::warn, Logger::warn),
        ERROR(null, Logger::isErrorEnabled, Logger::error, Logger::error, Logger::error);

        private final @Nullable PromotedLogLevel promotableAs;
        private final @NotNull Predicate<Logger> enabledCheck;
        private final @NotNull BiConsumer<Logger, String> messageEmitter;
        private final @NotNull TriConsumer<Logger, String, Throwable> throwableEmitter;
        private final @NotNull TriConsumer<Logger, String, Object[]> argsEmitter;

        LogLevel(
                @Nullable PromotedLogLevel promotableAs,
                @NotNull Predicate<Logger> enabledCheck,
                @NotNull BiConsumer<Logger, String> messageEmitter,
                @NotNull TriConsumer<Logger, String, Throwable> throwableEmitter,
                @NotNull TriConsumer<Logger, String, Object[]> argsEmitter
        ) {
            this.promotableAs = promotableAs;
            this.enabledCheck = enabledCheck;
            this.messageEmitter = messageEmitter;
            this.throwableEmitter = throwableEmitter;
            this.argsEmitter = argsEmitter;
        }

        @Nullable PromotedLogLevel promotableAs() {
            return promotableAs;
        }

        @NotNull String promotionTag() {
            return promotableAs != null ? promotableAs.tag() : "";
        }

        boolean isNativeEnabled(@NotNull Logger logger) {
            return enabledCheck.test(logger);
        }

        void emit(@NotNull Logger logger, @NotNull String message) {
            messageEmitter.accept(logger, message);
        }

        void emit(@NotNull Logger logger, @NotNull String message, @Nullable Throwable throwable) {
            throwableEmitter.accept(logger, message, throwable);
        }

        void emitFormatted(@NotNull Logger logger, @NotNull String format, @Nullable Object @NotNull [] args) {
            if (args.length == 0) {
                emit(logger, format);
            } else {
                argsEmitter.accept(logger, format, normalizeArgs(args));
            }
        }
    }
}
