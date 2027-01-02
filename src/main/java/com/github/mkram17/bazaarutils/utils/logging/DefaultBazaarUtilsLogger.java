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
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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

@NullMarked
public final class DefaultBazaarUtilsLogger implements BazaarUtilsLogger {
    private static final int MAX_DEDUP_KEYS = 512;

    private static final Logger SLF4J_ROOT = LoggerFactory.getLogger("BazaarUtils");

    static final DefaultBazaarUtilsLogger ROOT = new DefaultBazaarUtilsLogger(SLF4J_ROOT, "", DeveloperTools.IS_DEV, () -> false);

    @DeveloperTool
    public static final DebugMultiSelect<PromotedLogLevel> PROMOTED_LEVELS = DeveloperTools.multiSelect(
            "observability/promote_logging_level",
            "Promotes selected BazaarUtils log levels to INFO.",
            PromotedLogLevel.values()
    );

    private final Logger delegate;
    private final String scope;
    private final boolean devEnvironment;
    private final String prefix;
    private final BooleanSupplier localPromotion;
    private final Ticker ticker;
    private final Cache<String, Boolean> seenOnceKeys = CacheBuilder.newBuilder()
            .maximumSize(MAX_DEDUP_KEYS)
            .build();
    private final KeyedThrottle<String> throttle;

    DefaultBazaarUtilsLogger(
            Logger delegate,
            String scope,
            boolean devEnvironment,
            BooleanSupplier localPromotion) {
        this(delegate, scope, devEnvironment, localPromotion, Ticker.systemTicker());
    }

    DefaultBazaarUtilsLogger(
            Logger delegate,
            String scope,
            boolean devEnvironment,
            BooleanSupplier localPromotion,
            LongSupplier nanoClock) {
        this(delegate, scope, devEnvironment, localPromotion, new Ticker() {
            @Override
            public long read() {
                return nanoClock.getAsLong();
            }
        });
    }

    DefaultBazaarUtilsLogger(
            Logger delegate,
            String scope,
            boolean devEnvironment,
            BooleanSupplier localPromotion,
            Ticker ticker) {
        this.delegate = delegate;
        this.scope = scope.trim();
        this.devEnvironment = devEnvironment;
        this.prefix = buildPrefix(this.scope, devEnvironment);
        this.localPromotion = localPromotion;
        this.ticker = ticker;
        this.throttle = new KeyedThrottle<>(MAX_DEDUP_KEYS, ticker);
    }

    static Set<PromotedLogLevel> getPromotedLevels() {
        return Set.copyOf(PROMOTED_LEVELS.get());
    }

    @Override
    public BazaarUtilsLogger child(String scope) {
        return child(scope, () -> false);
    }

    @Override
    public BazaarUtilsLogger child(String scope, BooleanSupplier extraPromotion) {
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
    public void trace(String message) {
        log(LogLevel.TRACE, message);
    }

    @Override
    public void trace(String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.TRACE, message, throwable);
    }

    @Override
    public void trace(String format, @Nullable Object... args) {
        logFormatted(LogLevel.TRACE, format, args);
    }

    @Override
    public void trace(Supplier<String> message) {
        logLazy(LogLevel.TRACE, message, null);
    }

    @Override
    public void trace(Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.TRACE, message, throwable);
    }

    // ── debug ────────────────────────────────────────────────────────────────

    @Override
    public void debug(String message) {
        log(LogLevel.DEBUG, message);
    }

    @Override
    public void debug(String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.DEBUG, message, throwable);
    }

    @Override
    public void debug(String format, @Nullable Object... args) {
        logFormatted(LogLevel.DEBUG, format, args);
    }

    @Override
    public void debug(Supplier<String> message) {
        logLazy(LogLevel.DEBUG, message, null);
    }

    @Override
    public void debug(Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.DEBUG, message, throwable);
    }

    // ── info ─────────────────────────────────────────────────────────────────

    @Override
    public void info(String message) {
        log(LogLevel.INFO, message);
    }

    @Override
    public void info(String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.INFO, message, throwable);
    }

    @Override
    public void info(String format, @Nullable Object... args) {
        logFormatted(LogLevel.INFO, format, args);
    }

    @Override
    public void info(Supplier<String> message) {
        logLazy(LogLevel.INFO, message, null);
    }

    @Override
    public void info(Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.INFO, message, throwable);
    }

    // ── warn ─────────────────────────────────────────────────────────────────

    @Override
    public void warn(String message) {
        log(LogLevel.WARN, message);
    }

    @Override
    public void warn(String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.WARN, message, throwable);
    }

    @Override
    public void warn(String format, @Nullable Object... args) {
        logFormatted(LogLevel.WARN, format, args);
    }

    @Override
    public void warn(Supplier<String> message) {
        logLazy(LogLevel.WARN, message, null);
    }

    @Override
    public void warn(Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.WARN, message, throwable);
    }

    // ── error ────────────────────────────────────────────────────────────────

    @Override
    public void error(String message) {
        log(LogLevel.ERROR, message);
    }

    @Override
    public void error(String message, @Nullable Throwable throwable) {
        logWithThrowable(LogLevel.ERROR, message, throwable);
    }

    @Override
    public void error(String format, @Nullable Object... args) {
        logFormatted(LogLevel.ERROR, format, args);
    }

    @Override
    public void error(Supplier<String> message) {
        logLazy(LogLevel.ERROR, message, null);
    }

    @Override
    public void error(Supplier<String> message, @Nullable Throwable throwable) {
        logLazy(LogLevel.ERROR, message, throwable);
    }

    // ── warnOnce ─────────────────────────────────────────────────────────────

    @Override
    public void warnOnce(String key, String message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", message));
        }
    }

    @Override
    public void warnOnce(String key, String message, @Nullable Throwable throwable) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", message), throwable);
        }
    }

    @Override
    public void warnOnce(String key, String format, @Nullable Object... args) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emitFormatted(delegate, formatMessage("", format), args);
        }
    }

    @Override
    public void warnOnce(String key, Supplier<String> message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            LogLevel.WARN.emit(delegate, formatMessage("", safeGet(message)));
        }
    }

    // ── warnThrottled ────────────────────────────────────────────────────────

    @Override
    public void warnThrottled(String key, Duration interval, String message) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(message)));
        }
    }

    @Override
    public void warnThrottled(String key, Duration interval, String message, @Nullable Throwable throwable) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(message)), throwable);
        }
    }

    @Override
    public void warnThrottled(String key, Duration interval, String format, @Nullable Object... args) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emitFormatted(delegate, formatMessage("", allowed.annotate(format)), args);
        }
    }

    @Override
    public void warnThrottled(String key, Duration interval, Supplier<String> message) {
        if (!delegate.isWarnEnabled()) return;
        if (throttle.tryAcquire(key, interval) instanceof KeyedThrottle.Permit.Allowed allowed) {
            LogLevel.WARN.emit(delegate, formatMessage("", allowed.annotate(safeGet(message))));
        }
    }

    // ── Unified Dispatch ─────────────────────────────────────────────────────

    private boolean isLevelEnabled(LogLevel level) {
        return level.isNativeEnabled(delegate) || (isPromoted(level) && delegate.isInfoEnabled());
    }

    private void log(LogLevel level, String message) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emit(delegate, formatMessage(level.promotionTag(), message));
        } else if (level.isNativeEnabled(delegate)) {
            level.emit(delegate, formatMessage("", message));
        }
    }

    private void logWithThrowable(LogLevel level, String message, @Nullable Throwable throwable) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emit(delegate, formatMessage(level.promotionTag(), message), throwable);
        } else if (level.isNativeEnabled(delegate)) {
            level.emit(delegate, formatMessage("", message), throwable);
        }
    }

    private void logFormatted(LogLevel level, String format, @Nullable Object[] args) {
        if (isPromoted(level) && delegate.isInfoEnabled()) {
            LogLevel.INFO.emitFormatted(delegate, formatMessage(level.promotionTag(), format), args);
        } else if (level.isNativeEnabled(delegate)) {
            level.emitFormatted(delegate, formatMessage("", format), args);
        }
    }

    private void logLazy(LogLevel level, Supplier<String> message, @Nullable Throwable throwable) {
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

    private boolean isPromoted(LogLevel level) {
        PromotedLogLevel promotable = level.promotableAs();
        if (promotable == null) return false;

        return Boolean.getBoolean(DEBUG_LOG_PROPERTY)
                || promotable.isPromoted(PROMOTED_LEVELS)
                || localPromotion.getAsBoolean();
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    private String formatMessage(String levelTag, String body) {
        return prefix + levelTag + body;
    }

    private static String safeGet(Supplier<String> supplier) {
        return Objects.toString(supplier.get(), "<null>");
    }

    private static @Nullable Object[] normalizeArgs(@Nullable Object[] args) {
        @Nullable Object[] normalized = new Object[args.length];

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

    private boolean tryAcquireOnce(String key) {
        if (seenOnceKeys.getIfPresent(key) != null) return false;

        return seenOnceKeys.asMap().putIfAbsent(key, Boolean.TRUE) == null;
    }

    private static String buildPrefix(String scope, boolean devEnvironment) {
        if (scope.isEmpty()) {
            return devEnvironment ? "" : "[BazaarUtils] ";
        }

        return devEnvironment ? "<" + scope + "> " : "[BazaarUtils/" + scope + "] ";
    }

    // ── Behavioral Log Level ─────────────────────────────────────────────────

    @FunctionalInterface
    private interface TriConsumer<A, B, C extends @Nullable Object> {
        void accept(A first, B second, C third);
    }

    private enum LogLevel {
        TRACE(PromotedLogLevel.TRACE, Logger::isTraceEnabled, Logger::trace, Logger::trace, Logger::trace),
        DEBUG(PromotedLogLevel.DEBUG, Logger::isDebugEnabled, Logger::debug, Logger::debug, Logger::debug),
        INFO(null, Logger::isInfoEnabled, Logger::info, Logger::info, Logger::info),
        WARN(null, Logger::isWarnEnabled, Logger::warn, Logger::warn, Logger::warn),
        ERROR(null, Logger::isErrorEnabled, Logger::error, Logger::error, Logger::error);

        private final @Nullable PromotedLogLevel promotableAs;
        private final Predicate<Logger> enabledCheck;
        private final BiConsumer<Logger, String> messageEmitter;
        private final TriConsumer<Logger, String, @Nullable Throwable> throwableEmitter;
        private final TriConsumer<Logger, String, @Nullable Object[]> argsEmitter;

        LogLevel(
                @Nullable PromotedLogLevel promotableAs,
                Predicate<Logger> enabledCheck,
                BiConsumer<Logger, String> messageEmitter,
                TriConsumer<Logger, String, @Nullable Throwable> throwableEmitter,
                TriConsumer<Logger, String, @Nullable Object[]> argsEmitter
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

        String promotionTag() {
            return promotableAs != null ? promotableAs.tag() : "";
        }

        boolean isNativeEnabled(Logger logger) {
            return enabledCheck.test(logger);
        }

        void emit(Logger logger, String message) {
            messageEmitter.accept(logger, message);
        }

        void emit(Logger logger, String message, @Nullable Throwable throwable) {
            throwableEmitter.accept(logger, message, throwable);
        }

        void emitFormatted(Logger logger, String format, @Nullable Object[] args) {
            if (args.length == 0) {
                emit(logger, format);
            } else {
                argsEmitter.accept(logger, format, normalizeArgs(args));
            }
        }
    }
}
