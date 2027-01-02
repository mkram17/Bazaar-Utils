package com.github.mkram17.bazaarutils.utils.logging;

import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugMultiSelect;

import java.time.Duration;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

@NullMarked
public sealed interface BazaarUtilsLogger permits DefaultBazaarUtilsLogger {
    String DEBUG_LOG_PROPERTY = "bazaarutils.debug.log";

    enum PromotedLogLevel implements StringRepresentable {
        DEBUG("debug", "[DEBUG] "),
        TRACE("trace", "[TRACE] ");

        private final String serializedName;
        private final String tag;

        PromotedLogLevel(String serializedName, String tag) {
            this.serializedName = serializedName;
            this.tag = tag;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }

        public String tag() {
            return tag;
        }

        public boolean isPromoted(DebugMultiSelect<PromotedLogLevel> selection) {
            return selection.isSelected(this);
        }
    }

    static BazaarUtilsLogger root() {
        return DefaultBazaarUtilsLogger.ROOT;
    }

    static BazaarUtilsLogger of(Class<?> owner) {
        return DefaultBazaarUtilsLogger.ROOT.child(owner.getSimpleName());
    }

    static BazaarUtilsLogger of(String scope) {
        return DefaultBazaarUtilsLogger.ROOT.child(scope);
    }

    static Set<PromotedLogLevel> getPromotedLevels() {
        return DefaultBazaarUtilsLogger.getPromotedLevels();
    }

    /** Wraps an expensive log argument so it is only evaluated and normalized when the target level is enabled. */
    static Supplier<?> lazy(Supplier<?> supplier) {
        return supplier;
    }

    BazaarUtilsLogger child(String scope);

    BazaarUtilsLogger child(String scope, BooleanSupplier extraPromotion);

    boolean isTraceEnabled();

    boolean isDebugEnabled();

    boolean isInfoEnabled();

    boolean isWarnEnabled();

    boolean isErrorEnabled();

    // ── trace ────────────────────────────────────────────────────────────────

    void trace(String message);

    void trace(String message, @Nullable Throwable throwable);

    void trace(String format, @Nullable Object... args);

    void trace(Supplier<String> message);

    void trace(Supplier<String> message, @Nullable Throwable throwable);

    // ── debug ────────────────────────────────────────────────────────────────

    void debug(String message);

    void debug(String message, @Nullable Throwable throwable);

    void debug(String format, @Nullable Object... args);

    void debug(Supplier<String> message);

    void debug(Supplier<String> message, @Nullable Throwable throwable);

    // ── info ─────────────────────────────────────────────────────────────────

    void info(String message);

    void info(String message, @Nullable Throwable throwable);

    void info(String format, @Nullable Object... args);

    void info(Supplier<String> message);

    void info(Supplier<String> message, @Nullable Throwable throwable);

    // ── warn ─────────────────────────────────────────────────────────────────

    void warn(String message);

    void warn(String message, @Nullable Throwable throwable);

    void warn(String format, @Nullable Object... args);

    void warn(Supplier<String> message);

    void warn(Supplier<String> message, @Nullable Throwable throwable);

    // ── error ────────────────────────────────────────────────────────────────

    void error(String message);

    void error(String message, @Nullable Throwable throwable);

    void error(String format, @Nullable Object... args);

    void error(Supplier<String> message);

    void error(Supplier<String> message, @Nullable Throwable throwable);

    // ── deduplicated / throttled warnings ────────────────────────────────────

    void warnOnce(String key, String message);

    void warnOnce(String key, String message, @Nullable Throwable throwable);

    void warnOnce(String key, String format, @Nullable Object... args);

    void warnOnce(String key, Supplier<String> message);

    void warnThrottled(String key, Duration interval, String message);

    void warnThrottled(String key, Duration interval, String message, @Nullable Throwable throwable);

    void warnThrottled(String key, Duration interval, String format, @Nullable Object... args);

    void warnThrottled(String key, Duration interval, Supplier<String> message);
}
