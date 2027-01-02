package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * General shutdown-flushable IO contract extending {@link OnClientStopping}.
 * Config, JSON storages, and persistent off-heap folders bind instances directly via
 * {@link Managed @FlushableIO.Managed} without any central coordinator module.
 */
@NullMarked
public interface FlushableIO extends OnClientStopping {
    String ioName();

    void flush();

    /**
     * When {@code true} (default), shutdown flush failures also persist a silent {@link ErrorReport}.
     * Set to {@code false} for final-drain stores (such as persistent {@code OffHeapFolderStorage})
     * to avoid recursive error report capture during shutdown.
     */
    default boolean captureShutdownErrors() {
        return true;
    }

    default void flushSafely(BazaarUtilsLogger log) {
        try {
            flush();
        } catch (Exception exception) {
            if (captureShutdownErrors()) {
                PlayerChat.errorSilent(
                        log,
                        ErrorSource.of("io/shutdown_flush").with(ioName()),
                        "Failed to flush " + ioName() + " during client shutdown",
                        exception,
                        ErrorReport.create().field("io", ioName()));
            } else {
                log.error("Failed to flush {} during client shutdown", ioName(), exception);
            }
        }
    }

    @Override
    default void onClientStopping(Minecraft client) {
        flushSafely(BazaarUtilsLogger.of(ioName()));
    }

    static FlushableIO of(String ioName, Runnable flusher) {
        return of(ioName, true, flusher);
    }

    static FlushableIO of(
            String ioName,
            boolean captureShutdownErrors,
            Runnable flusher
    ) {
        return new FlushableIO() {
            @Override
            public String ioName() {
                return ioName;
            }

            @Override
            public boolean captureShutdownErrors() {
                return captureShutdownErrors;
            }

            @Override
            public void flush() {
                flusher.run();
            }

            @Override
            public String toString() {
                return "FlushableIO[" + ioName + "]";
            }
        };
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Registers a {@link FlushableIO} shutdown hook ordered by priority (lower runs earlier). */
    @BazaarUtilsBinding(contract = FlushableIO.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    @interface Managed {
        int priority() default 0;
    }
}
