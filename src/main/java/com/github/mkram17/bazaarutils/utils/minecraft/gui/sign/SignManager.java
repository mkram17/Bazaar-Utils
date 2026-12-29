package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.Iterator;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;

public class SignManager {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SignManager.class);
    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("gui/sign", DebugDumpTopic.id("screen/history"));
    /**
     * How long a queued handler stays eligible for the next sign.
     *
     * <p>Expiry rather than clearing on container close: the chest closing is the same server-side
     * transition that opens the sign, so a close-triggered clear races the very sign open it is
     * meant to serve. SkyblockAPI posts {@code ContainerCloseEvent} a tick behind the clientbound
     * close packet, which usually puts it after the sign open — but only usually.
     */
    private static final long HANDLER_TTL_MILLIS = 5_000L;

    /** Handlers queued for the next matching sign open; drained by {@link SignQueueDispatcher} in order. */
    private static final Queue<PendingHandler> PENDING = new ConcurrentLinkedQueue<>();

    /**
     * Queues a handler for the next sign that matches {@code expectedLayout}. Non-matching
     * signs leave this handler queued until a matching sign opens or {@link #HANDLER_TTL_MILLIS}
     * elapses. Return {@link Result#CONSUMED} once you've claimed the sign so nothing else queued
     * fires on it.
     */
    public static void runOnNextSignOpen(
            @NotNull SignLayout<?> expectedLayout,
            @NotNull Function<SignOpenEvent, Result> handler) {
        PENDING.removeIf(PendingHandler::isExpired);
        PENDING.add(PendingHandler.of(expectedLayout, handler));
    }

    public static int pendingCount() {
        return (int) PENDING.stream().filter(handler -> !handler.isExpired()).count();
    }

    /** Updates four sign lines on the client thread, retrying briefly if no sign is available. */
    public static void setSignText(@NotNull String text, boolean closeAfter) {
        setSignTextInternal(text, closeAfter, 5);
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
                    ERRORS.of("close"),
                    "Unknown error while closing sign",
                    e,
                    ErrorReport.create());
        }
    }

    static void dispatch(@NotNull SignOpenEvent event, @NotNull ScreenContext context) {
        Iterator<PendingHandler> iterator = PENDING.iterator();
        while (iterator.hasNext()) {
            PendingHandler pending = iterator.next();
            if (pending.isExpired()) {
                iterator.remove();
                continue;
            }
            if (!pending.expectedLayout().matches(context)) {
                continue;
            }

            iterator.remove();
            if (!pending.handler().apply(event).propagate()) {
                // Claiming the sign also discards the rest: they were queued for a different one.
                PENDING.clear();
                break;
            }
        }
    }

    static void clearPending() {
        PENDING.clear();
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
                AbstractSignEditScreenAccessor signScreen = (AbstractSignEditScreenAccessor) context.get().screen();
                String[] lines = text.split("\n", 4);
                int originalRow = signScreen.bazaarutils$getLine();

                for (int i = 0; i < 4; i++) {
                    signScreen.bazaarutils$setLine(i);
                    signScreen.bazaarutils$setMessage(i < lines.length ? lines[i] : "");
                }

                signScreen.bazaarutils$setLine(originalRow);

                if (closeAfter) closeSign();
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        ERRORS.of("set_text"),
                        "Error executing sign text update",
                        exception,
                        ErrorReport.create().field("text", text).field("closeAfter", closeAfter));
            }
        });
    }

    private static void syncSignScreen() {
        ScreenManager.getScreen(SignEditScreen.class).ifPresent(live -> {
            boolean outOfSync = ScreenManager.getInstance().current()
                    .map(context -> context.screen() != live)
                    .orElse(true);

            if (outOfSync) ScreenManager.getInstance().setCurrentScreen(live);
        });
    }

    private record PendingHandler(
            @NotNull SignLayout<?> expectedLayout,
            @NotNull Function<SignOpenEvent, Result> handler,
            long expiresAtMillis) {
        static @NotNull PendingHandler of(
                @NotNull SignLayout<?> expectedLayout,
                @NotNull Function<SignOpenEvent, Result> handler) {
            return new PendingHandler(expectedLayout, handler, System.currentTimeMillis() + HANDLER_TTL_MILLIS);
        }

        boolean isExpired() {
            return System.currentTimeMillis() > expiresAtMillis;
        }
    }

    @BazaarUtilsModule
    public static final class SignQueueDispatcher {

        @Subscription(priority = Priority.FIRST)
        private void onSignOpen(@NotNull SignOpenEvent event) {
            ScreenContext context = ScreenManager.getInstance()
                    .find(event.getScreen())
                    .orElseGet(() -> new ScreenContext(
                            event.getScreen(),
                            ScreenManager.matchType(event.getScreen()).orElse(null)));
            dispatch(event, context);
        }
    }
}
