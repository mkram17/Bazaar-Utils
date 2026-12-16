package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.mixin.AccessorSignEditScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.annotations.modules.PreInitModule;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import org.jetbrains.annotations.NotNull;

import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

public class SignManager {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SignManager.class);
    /**
     * How long a queued handler stays eligible for the next sign.
     *
     * <p>Expiry rather than clearing on container close: the chest closing is the same server-side
     * transition that opens the sign, so a close-triggered clear races the very sign open it is
     * meant to serve. SkyblockAPI posts {@code ContainerCloseEvent} a tick behind the clientbound
     * close packet, which usually puts it after the sign open — but only usually.
     */
    private static final long HANDLER_TTL_MILLIS = 5_000L;

    private record PendingHandler(@NotNull Function<SignOpenEvent, Result> handler, long expiresAtMillis) {
        static @NotNull PendingHandler of(@NotNull Function<SignOpenEvent, Result> handler) {
            return new PendingHandler(handler, System.currentTimeMillis() + HANDLER_TTL_MILLIS);
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAtMillis;
        }
    }

    /** Handlers queued for the next sign open; drained by {@link SignQueueDispatcher} in order. */
    private static final Queue<PendingHandler> PENDING = new ConcurrentLinkedQueue<>();

    @PreInitModule
    public static final class SignQueueDispatcher extends BUListener {
        @Subscription(priority = Priority.FIRST)
        private void onSignOpen(@NotNull SignOpenEvent event) {
            PendingHandler pending;

            while ((pending = PENDING.poll()) != null) {
                if (pending.isExpired()) continue;

                if (!pending.handler().apply(event).propagate()) {
                    // Claiming the sign also discards the rest: they were queued for a different one.
                    PENDING.clear();

                    break;
                }
            }
        }
    }

    /**
     * Queues a handler for the next sign that opens. Handlers run in order against a single
     * {@link SignOpenEvent}; return {@link Result#CONSUMED} once you've claimed the sign so
     * nothing else queued fires on it. A handler whose sign never opens expires after
     * {@link #HANDLER_TTL_MILLIS}, so it can't fire on some later, unrelated one.
     */
    public static void runOnNextSignOpen(@NotNull Function<SignOpenEvent, Result> handler) {
        PENDING.removeIf(PendingHandler::isExpired);
        PENDING.add(PendingHandler.of(handler));
    }

    public static int pendingCount() {
        return (int) PENDING.stream().filter(handler -> !handler.isExpired()).count();
    }

    /** Updates four sign lines on the client thread, retrying briefly if no sign is available. */
    public static void setSignText(@NotNull String text, boolean closeAfter) {
        setSignTextInternal(text, closeAfter, 5);
    }


    private static void setSignTextInternal(@NotNull String text, boolean closeAfter, int attemptsLeft) {
        if (attemptsLeft <= 0) {
            LOG.warn("Failed to set sign text: max attempts reached.");

            return;
        }

        Minecraft.getInstance().execute(() -> {
            syncSignScreen();

            Optional<ScreenContext> context = ScreenManager.getInstance().current();

            if (context.isEmpty() || !(context.get().screen() instanceof SignEditScreen)) {
                TickScheduler.schedule(4, () -> setSignTextInternal(text, closeAfter, attemptsLeft - 1));

                return;
            }

            try {
                AccessorSignEditScreen signScreen = (AccessorSignEditScreen) context.get().screen();
                String[] lines = text.split("\n", 4);
                int originalRow = signScreen.getLine();

                for (int i = 0; i < 4; i++) {
                    signScreen.setLine(i);
                    signScreen.callSetMessage(i < lines.length ? lines[i] : "");
                }

                signScreen.setLine(originalRow);

                if (closeAfter) closeSign();
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        "sign-set-text-error",
                        "Error executing sign text update",
                        exception,
                        ErrorReport.create().field("text", text).field("closeAfter", closeAfter).attach(DebugDumpTopic.SCREEN_HISTORY));
            }
        });
    }

    public static void closeSign() {
        try {
            LOG.debug("Closing sign");

            syncSignScreen();

            ScreenManager.getInstance().current()
                    .map(ScreenContext::screen)
                    .ifPresentOrElse(
                            screen -> Minecraft.getInstance().execute(screen::onClose),
                            () -> LOG.warn("Error closing sign: not in a sign screen")
                    );
        } catch (Exception e) {
            PlayerChat.error(
                    LOG,
                    "sign-close-unknown-error",
                    "Unknown error while closing sign",
                    e,
                    ErrorReport.withTopics(DebugDumpTopic.SCREEN_HISTORY));
        }
    }

    private static void syncSignScreen() {
        ScreenManager.getScreen(SignEditScreen.class).ifPresent(live -> {
            boolean outOfSync = ScreenManager.getInstance().current()
                    .map(context -> context.screen() != live)
                    .orElse(true);

            if (outOfSync) ScreenManager.getInstance().setCurrentScreen(live);
        });
    }
}
