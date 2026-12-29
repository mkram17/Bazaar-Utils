package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;

/**
 * General shutdown-flushable IO contract extending {@link OnClientStopping}.
 * Config, JSON storages, and persistent off-heap folders bind instances directly via
 * {@code @BazaarUtilsBinding} without any central coordinator module.
 */
public interface FlushableIO extends OnClientStopping {
    @NotNull String ioName();

    void flush();

    /**
     * When {@code true} (default), shutdown flush failures also persist a silent {@link ErrorReport}.
     * Set to {@code false} for final-drain stores (such as persistent {@code OffHeapFolderStorage})
     * to avoid recursive error report capture during shutdown.
     */
    default boolean captureShutdownErrors() {
        return true;
    }

    default void flushSafely(@NotNull BazaarUtilsLogger log) {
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
    default void onClientStopping(@NotNull Minecraft client) {
        flushSafely(BazaarUtilsLogger.of(ioName()));
    }

    static @NotNull FlushableIO of(@NotNull String ioName, @NotNull Runnable flusher) {
        return of(ioName, true, flusher);
    }

    static @NotNull FlushableIO of(
            @NotNull String ioName,
            boolean captureShutdownErrors,
            @NotNull Runnable flusher
    ) {
        return new FlushableIO() {
            @Override
            public @NotNull String ioName() {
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
            public @NotNull String toString() {
                return "FlushableIO[" + ioName + "]";
            }
        };
    }
}
