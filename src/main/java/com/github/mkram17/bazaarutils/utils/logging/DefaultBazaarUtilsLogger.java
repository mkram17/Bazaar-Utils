package com.github.mkram17.bazaarutils.utils.logging;

import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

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
    private final LongSupplier nanoClock;
    private final Cache<String, Boolean> seenOnceKeys = CacheBuilder.newBuilder()
            .maximumSize(MAX_DEDUP_KEYS)
            .build();
    private final LoadingCache<String, ThrottleState> throttledKeys = CacheBuilder.newBuilder()
            .maximumSize(MAX_DEDUP_KEYS)
            .build(CacheLoader.from(ignored -> new ThrottleState()));

    DefaultBazaarUtilsLogger(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion) {
        this(delegate, scope, devEnvironment, localPromotion, System::nanoTime);
    }

    DefaultBazaarUtilsLogger(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion,
            @NotNull LongSupplier nanoClock) {
        this.delegate = delegate;
        this.scope = scope.trim();
        this.devEnvironment = devEnvironment;
        this.prefix = buildPrefix(this.scope, devEnvironment);
        this.localPromotion = localPromotion;
        this.nanoClock = nanoClock;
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

        return new DefaultBazaarUtilsLogger(delegate, mergedScope, devEnvironment, mergedPromotion, nanoClock);
    }

    @Override
    public boolean isTraceEnabled() {
        return delegate.isTraceEnabled() || (isTracePromoted() && delegate.isInfoEnabled());
    }

    @Override
    public boolean isDebugEnabled() {
        return delegate.isDebugEnabled() || (isDebugPromoted() && delegate.isInfoEnabled());
    }

    @Override
    public boolean isInfoEnabled() {
        return delegate.isInfoEnabled();
    }

    @Override
    public boolean isWarnEnabled() {
        return delegate.isWarnEnabled();
    }

    @Override
    public boolean isErrorEnabled() {
        return delegate.isErrorEnabled();
    }

    // ── trace ────────────────────────────────────────────────────────────────

    @Override
    public void trace(@NotNull String message) {
        if (isTracePromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[TRACE] ", message));
        } else if (delegate.isTraceEnabled()) {
            delegate.trace(formatMessage("", message));
        }
    }

    @Override
    public void trace(@NotNull String message, @Nullable Throwable throwable) {
        if (isTracePromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[TRACE] ", message), throwable);
        } else if (delegate.isTraceEnabled()) {
            delegate.trace(formatMessage("", message), throwable);
        }
    }

    @Override
    public void trace(@NotNull String format, Object... args) {
        if (isTracePromoted() && delegate.isInfoEnabled()) {
            emitInfo(formatMessage("[TRACE] ", format), args);
        } else if (delegate.isTraceEnabled()) {
            emitTrace(formatMessage("", format), args);
        }
    }

    @Override
    public void trace(@NotNull Supplier<String> message) {
        if (isTracePromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[TRACE] ", safeGet(message)));
        } else if (delegate.isTraceEnabled()) {
            delegate.trace(formatMessage("", safeGet(message)));
        }
    }

    @Override
    public void trace(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        if (isTracePromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[TRACE] ", safeGet(message)), throwable);
        } else if (delegate.isTraceEnabled()) {
            delegate.trace(formatMessage("", safeGet(message)), throwable);
        }
    }

    // ── debug ────────────────────────────────────────────────────────────────

    @Override
    public void debug(@NotNull String message) {
        if (isDebugPromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[DEBUG] ", message));
        } else if (delegate.isDebugEnabled()) {
            delegate.debug(formatMessage("", message));
        }
    }

    @Override
    public void debug(@NotNull String message, @Nullable Throwable throwable) {
        if (isDebugPromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[DEBUG] ", message), throwable);
        } else if (delegate.isDebugEnabled()) {
            delegate.debug(formatMessage("", message), throwable);
        }
    }

    @Override
    public void debug(@NotNull String format, Object... args) {
        if (isDebugPromoted() && delegate.isInfoEnabled()) {
            emitInfo(formatMessage("[DEBUG] ", format), args);
        } else if (delegate.isDebugEnabled()) {
            emitDebug(formatMessage("", format), args);
        }
    }

    @Override
    public void debug(@NotNull Supplier<String> message) {
        if (isDebugPromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[DEBUG] ", safeGet(message)));
        } else if (delegate.isDebugEnabled()) {
            delegate.debug(formatMessage("", safeGet(message)));
        }
    }

    @Override
    public void debug(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        if (isDebugPromoted() && delegate.isInfoEnabled()) {
            delegate.info(formatMessage("[DEBUG] ", safeGet(message)), throwable);
        } else if (delegate.isDebugEnabled()) {
            delegate.debug(formatMessage("", safeGet(message)), throwable);
        }
    }

    // ── info ─────────────────────────────────────────────────────────────────

    @Override
    public void info(@NotNull String message) {
        if (delegate.isInfoEnabled()) {
            delegate.info(formatMessage("", message));
        }
    }

    @Override
    public void info(@NotNull String message, @Nullable Throwable throwable) {
        if (delegate.isInfoEnabled()) {
            delegate.info(formatMessage("", message), throwable);
        }
    }

    @Override
    public void info(@NotNull String format, Object... args) {
        if (delegate.isInfoEnabled()) {
            emitInfo(formatMessage("", format), args);
        }
    }

    @Override
    public void info(@NotNull Supplier<String> message) {
        if (delegate.isInfoEnabled()) {
            delegate.info(formatMessage("", safeGet(message)));
        }
    }

    @Override
    public void info(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        if (delegate.isInfoEnabled()) {
            delegate.info(formatMessage("", safeGet(message)), throwable);
        }
    }

    // ── warn ─────────────────────────────────────────────────────────────────

    @Override
    public void warn(@NotNull String message) {
        if (delegate.isWarnEnabled()) {
            delegate.warn(formatMessage("", message));
        }
    }

    @Override
    public void warn(@NotNull String message, @Nullable Throwable throwable) {
        if (delegate.isWarnEnabled()) {
            delegate.warn(formatMessage("", message), throwable);
        }
    }

    @Override
    public void warn(@NotNull String format, Object... args) {
        if (delegate.isWarnEnabled()) {
            emitWarn(formatMessage("", format), args);
        }
    }

    @Override
    public void warn(@NotNull Supplier<String> message) {
        if (delegate.isWarnEnabled()) {
            delegate.warn(formatMessage("", safeGet(message)));
        }
    }

    @Override
    public void warn(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        if (delegate.isWarnEnabled()) {
            delegate.warn(formatMessage("", safeGet(message)), throwable);
        }
    }

    // ── error ────────────────────────────────────────────────────────────────

    @Override
    public void error(@NotNull String message) {
        if (delegate.isErrorEnabled()) {
            delegate.error(formatMessage("", message));
        }
    }

    @Override
    public void error(@NotNull String message, @Nullable Throwable throwable) {
        if (delegate.isErrorEnabled()) {
            delegate.error(formatMessage("", message), throwable);
        }
    }

    @Override
    public void error(@NotNull String format, Object... args) {
        if (delegate.isErrorEnabled()) {
            emitError(formatMessage("", format), args);
        }
    }

    @Override
    public void error(@NotNull Supplier<String> message) {
        if (delegate.isErrorEnabled()) {
            delegate.error(formatMessage("", safeGet(message)));
        }
    }

    @Override
    public void error(@NotNull Supplier<String> message, @Nullable Throwable throwable) {
        if (delegate.isErrorEnabled()) {
            delegate.error(formatMessage("", safeGet(message)), throwable);
        }
    }

    // ── warnOnce ─────────────────────────────────────────────────────────────

    @Override
    public void warnOnce(@NotNull String key, @NotNull String message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            delegate.warn(formatMessage("", message));
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull String message, @Nullable Throwable throwable) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            delegate.warn(formatMessage("", message), throwable);
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull String format, Object... args) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            emitWarn(formatMessage("", format), args);
        }
    }

    @Override
    public void warnOnce(@NotNull String key, @NotNull Supplier<String> message) {
        if (delegate.isWarnEnabled() && tryAcquireOnce(key)) {
            delegate.warn(formatMessage("", safeGet(message)));
        }
    }

    // ── warnThrottled ────────────────────────────────────────────────────────

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message) {
        if (!delegate.isWarnEnabled()) return;

        int suppressed = tryAcquireThrottled(key, interval);

        if (suppressed >= 0) {
            delegate.warn(formatMessage("", appendSuppressed(message, suppressed)));
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String message, @Nullable Throwable throwable) {
        if (!delegate.isWarnEnabled()) return;

        int suppressed = tryAcquireThrottled(key, interval);

        if (suppressed >= 0) {
            delegate.warn(formatMessage("", appendSuppressed(message, suppressed)), throwable);
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull String format, Object... args) {
        if (!delegate.isWarnEnabled()) return;

        int suppressed = tryAcquireThrottled(key, interval);

        if (suppressed >= 0) {
            emitWarn(formatMessage("", appendSuppressed(format, suppressed)), args);
        }
    }

    @Override
    public void warnThrottled(@NotNull String key, @NotNull Duration interval, @NotNull Supplier<String> message) {
        if (!delegate.isWarnEnabled()) return;

        int suppressed = tryAcquireThrottled(key, interval);

        if (suppressed >= 0) {
            delegate.warn(formatMessage("", appendSuppressed(safeGet(message), suppressed)));
        }
    }

    // ── Internal helpers ─────────────────────────────────────────────────────

    private @NotNull String formatMessage(@NotNull String levelTag, @NotNull String body) {
        return prefix + levelTag + body;
    }

    private static @NotNull String appendSuppressed(@NotNull String text, int suppressed) {
        return suppressed > 0 ? text + " (+" + suppressed + " suppressed)" : text;
    }

    private static @NotNull String safeGet(@NotNull Supplier<String> supplier) {
        return Objects.toString(supplier.get(), "<null>");
    }

    private void emitTrace(@NotNull String formattedPattern, @Nullable Object... args) {
        if (args == null || args.length == 0) {
            delegate.trace(formattedPattern);
        } else {
            delegate.trace(formattedPattern, normalizeArgs(args));
        }
    }

    private void emitDebug(@NotNull String formattedPattern, @Nullable Object... args) {
        if (args == null || args.length == 0) {
            delegate.debug(formattedPattern);
        } else {
            delegate.debug(formattedPattern, normalizeArgs(args));
        }
    }

    private void emitInfo(@NotNull String formattedPattern, @Nullable Object... args) {
        if (args == null || args.length == 0) {
            delegate.info(formattedPattern);
        } else {
            delegate.info(formattedPattern, normalizeArgs(args));
        }
    }

    private void emitWarn(@NotNull String formattedPattern, @Nullable Object... args) {
        if (args == null || args.length == 0) {
            delegate.warn(formattedPattern);
        } else {
            delegate.warn(formattedPattern, normalizeArgs(args));
        }
    }

    private void emitError(@NotNull String formattedPattern, @Nullable Object... args) {
        if (args == null || args.length == 0) {
            delegate.error(formattedPattern);
        } else {
            delegate.error(formattedPattern, normalizeArgs(args));
        }
    }

    private static Object[] normalizeArgs(Object[] args) {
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
            case Describable describable -> describable.describe();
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

    private int tryAcquireThrottled(@NotNull String key, @NotNull Duration interval) {
        return throttledKeys.getUnchecked(key)
                .tryAcquire(nanoClock.getAsLong(), Math.max(0L, interval.toNanos()));
    }

    private static boolean isGlobalDebugPromoted() {
        return PROMOTED_LEVELS.isSelected(PromotedLogLevel.DEBUG);
    }

    private static boolean isGlobalTracePromoted() {
        return PROMOTED_LEVELS.isSelected(PromotedLogLevel.TRACE);
    }

    private static @NotNull String buildPrefix(@NotNull String scope, boolean devEnvironment) {
        if (scope.isEmpty()) {
            return devEnvironment ? "" : "[BazaarUtils] ";
        }

        return devEnvironment ? "<" + scope + "> " : "[BazaarUtils/" + scope + "] ";
    }

    private static boolean isJvmDebugLogEnabled() {
        return Boolean.getBoolean(DEBUG_LOG_PROPERTY);
    }

    private boolean isDebugPromoted() {
        return isJvmDebugLogEnabled()
                || isGlobalDebugPromoted()
                || localPromotion.getAsBoolean();
    }

    private boolean isTracePromoted() {
        return isJvmDebugLogEnabled()
                || isGlobalTracePromoted()
                || localPromotion.getAsBoolean();
    }

    private static final class ThrottleState {
        private long lastEmitNanos;
        private boolean initialized;
        private int suppressed;

        synchronized int tryAcquire(long nowNanos, long intervalNanos) {
            if (!initialized || (nowNanos - lastEmitNanos) >= intervalNanos) {
                initialized = true;
                lastEmitNanos = nowNanos;
                int count = suppressed;
                suppressed = 0;
                return count;
            }
            suppressed++;
            return -1;
        }
    }
}
