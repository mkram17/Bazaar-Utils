package com.github.mkram17.bazaarutils.utils.minecraft.gui.sign;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.AbstractSignEditScreenAccessor;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SignLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Coordinates one-shot actions on the next opening {@link SignEditScreen} and writes/closes sign
 * screens bound directly to their {@link SignEditScreen} instance.
 *
 * <p>At most one pending sign action exists at a time (last-write-wins): Minecraft can only open
 * one sign screen at a time, and any new trigger supersedes a prior one. The pending slot is
 * cleared immediately on sign open (whether matched, mismatched, or throwing), on navigating to
 * any non-sign screen, on profile change or server disconnect, and after {@link #HANDLER_TTL_NANOS}
 * as a backstop if the player closes the triggering container and walks away.
 */
@BazaarUtilsModule
public final class SignManager {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SignManager.class);

    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("gui/sign", DebugDumpTopic.id("screen/history"));

    /**
     * Backstop TTL if the player closes the triggering container ({@code next == null}) without
     * opening another screen. Clearing on {@code next == null} is avoided because a container-close
     * packet can precede the sign-open packet it is meant to serve.
     */
    private static final long HANDLER_TTL_NANOS = Duration.ofSeconds(5).toNanos();

    private static final AtomicReference<@Nullable PendingSign> PENDING = new AtomicReference<>();

    /**
     * Arms a one-shot callback for the next {@link SignEditScreen} that matches
     * {@code expectedLayout}, replacing any previously armed action.
     */
    public static void onNextSignOpen(
            @NotNull SignLayout<?> expectedLayout,
            @NotNull Consumer<SignEditScreen> onOpen) {
        PENDING.set(PendingSign.of(expectedLayout, onOpen));
    }

    /** Clears any armed pending sign action. */
    public static void cancelPending() {
        PENDING.set(null);
    }

    /** Returns the layout of the currently armed, unexpired pending sign action, if any. */
    public static @NotNull Optional<SignLayout<?>> pendingLayout() {
        PendingSign current = PENDING.get();
        if (current == null) return Optional.empty();
        if (current.isExpired()) {
            PENDING.compareAndSet(current, null);
            return Optional.empty();
        }
        return Optional.of(current.expectedLayout());
    }

    /**
     * Writes up to four newline-delimited lines synchronously onto {@code sign}, restoring its
     * active cursor row, and optionally schedules {@link #closeSign(SignEditScreen)}.
     */
    public static void setSignText(@NotNull SignEditScreen sign, @NotNull String text, boolean closeAfter) {
        try {
            AbstractSignEditScreenAccessor accessor = (AbstractSignEditScreenAccessor) sign;
            String[] lines = text.split("\n", 4);
            int originalRow = accessor.bazaarutils$getLine();

            for (int i = 0; i < 4; i++) {
                accessor.bazaarutils$setLine(i);
                accessor.bazaarutils$setMessage(i < lines.length ? lines[i] : "");
            }

            accessor.bazaarutils$setLine(originalRow);

            if (closeAfter) {
                closeSign(sign);
            }
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("set_text"),
                    "Error executing sign text update",
                    exception,
                    ErrorReport.create().field("text", text).field("closeAfter", closeAfter));
        }
    }

    /**
     * Schedules {@link SignEditScreen#onClose()} on the next client event-loop turn, guarded by
     * identity against {@code sign} so it neither re-enters screen-open dispatch nor closes a
     * different sign.
     */
    public static void closeSign(@NotNull SignEditScreen sign) {
        try {
            Minecraft client = Minecraft.getInstance();
            if (client == null) {
                LOG.warn("Error closing sign: client unavailable");

                return;
            }

            LOG.debug("Scheduling close for sign {}", ScreenContext.idOf(sign));
            client.schedule(() -> {
                if (client.gui != null && client.gui.screen() == sign) {
                    sign.onClose();
                }
            });
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("close"),
                    "Unknown error while closing sign",
                    exception,
                    ErrorReport.create());
        }
    }

    // ── Event Lifecycle ───────────────────────────────────────────────────────

    @Subscription(priority = Priority.NORMAL)
    private void onScreenChange(@NotNull ScreenChangeEvent.Pre event) {
        Screen next = event.getNewScreen();
        if (next != null && !(next instanceof SignEditScreen)) {
            PENDING.set(null);
        }
    }

    @Subscription(priority = Priority.FIRST)
    private void onSignOpen(@NotNull SignOpenEvent event) {
        PendingSign pending = PENDING.getAndSet(null);
        if (pending == null || pending.isExpired()) {
            return;
        }

        ScreenContext context = event.getScreenContext();
        if (context == null) {
            context = ScreenManager.getInstance()
                    .find(event.getScreen())
                    .orElseGet(() -> new ScreenContext(
                            event.getScreen(),
                            ScreenManager.matchType(event.getScreen()).orElse(null)));
        }

        if (!pending.expectedLayout().matches(context)) {
            LOG.debug("Discarded pending sign action for {} — opened sign matched {}",
                    pending.expectedLayout().getScreen().name(),
                    context.type().map(Object::toString).orElse("unmatched"));

            return;
        }

        pending.onOpen().accept(event.getScreen());
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        PENDING.set(null);
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        PENDING.set(null);
    }

    private record PendingSign(
            @NotNull SignLayout<?> expectedLayout,
            @NotNull Consumer<SignEditScreen> onOpen,
            long expiresAtNanos) {
        static @NotNull PendingSign of(
                @NotNull SignLayout<?> expectedLayout,
                @NotNull Consumer<SignEditScreen> onOpen) {
            return new PendingSign(expectedLayout, onOpen, System.nanoTime() + HANDLER_TTL_NANOS);
        }

        boolean isExpired() {
            return System.nanoTime() - expiresAtNanos > 0L;
        }
    }
}
