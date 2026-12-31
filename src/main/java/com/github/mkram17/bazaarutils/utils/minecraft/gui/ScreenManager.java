package com.github.mkram17.bazaarutils.utils.minecraft.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SignOpenEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/** Tracks screen history before assignment; recognised screen types do not guarantee loaded contents. */
@BazaarUtilsModule
public class ScreenManager implements OnModuleInit {
    public static final String UNKNOWN_SCREEN_ID = "unknown";

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ScreenManager.class);
    private static final @NotNull ErrorSource.Scope ERRORS =
            ErrorSource.scopeIds("gui/screen", DebugDumpTopic.id("screen/history"));
    private static final Set<ScreenType> types = ConcurrentHashMap.newKeySet();

    private static volatile ScreenManager instance;

    private final Function<Screen, Optional<ScreenType>> matcher;
    private final ScreenHistory history = new ScreenHistory();

    /**
     * Retains the context of the most recently closed screen across the synchronous
     * {@link ScreenChangeEvent.Pre} → {@link ScreenChangeEvent.Post} pair so
     * {@link #find(Screen)} (and {@code @OnlyBazaarScreen(previous = true)}) resolves
     * reliably for every closing screen, not only {@link SignEditScreen}. Cleared at
     * {@link Priority#LAST} in {@link #onScreenChangePost} so no screen reference leaks.
     */
    private @Nullable ScreenContext lastClosed = null;

    /**
     * True immediately after a screen closes that is known to cause the server to
     * open a follow-up screen, leaving Minecraft momentarily with no current screen
     * between the two (so the follow-up arrives with prev=null).
     * <p>
     * This distinguishes two structurally identical events:
     *   (a) prev=null, next=Screen after a follow-up close → history is valid, keep it
     *   (b) prev=null, next=Screen from the game world     → history is stale, clear it
     * Reset as soon as the follow-up screen is pushed.
     */
    private boolean expectingServerFollowUp = false;

    public ScreenManager() {
        this(ScreenManager::matchType);
        instance = this;
    }

    ScreenManager(@NotNull Function<Screen, Optional<ScreenType>> matcher) {
        this.matcher = matcher;
    }

    public static @NotNull ScreenManager getInstance() {
        ScreenManager current = instance;
        if (current == null) {
            current = new ScreenManager();
        }
        return current;
    }

    public static void register(@NotNull ScreenType type) {
        if (!types.add(type)) {
            PlayerChat.errorSilent(
                    LOG,
                    ErrorSource.of("gui/screen/type_duplicate").with(type.name()),
                    "ScreenType registered twice: " + type,
                    null,
                    ErrorReport.create().field("screenType", type.name()));
        }
    }

    public static @NotNull Optional<ScreenType> matchType(@NotNull Screen screen) {
        ScreenType fallback = null;

        for (ScreenType type : types) {
            try {
                if (!type.test(screen)) continue;
                if (type instanceof BazaarScreenType bst && bst.isEager()) {
                    if (fallback == null) fallback = type;
                } else {
                    return Optional.of(type);
                }
            } catch (Exception exception) {
                PlayerChat.error(
                        LOG,
                        ERRORS.of("type_predicate").with(type.name()),
                        "ScreenType " + type.name() + " predicate threw for " + screen.getClass().getSimpleName(),
                        exception,
                        ErrorReport.create()
                                .field("screenType", type.name())
                                .field("screenClass", screen.getClass().getName()));
            }
        }

        return Optional.ofNullable(fallback);
    }

    @Override
    public void onModuleInit() {
        BazaarScreenType.registerAll();
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> setCurrentScreen(screen));
    }

    @Subscription(priority = Priority.FIRST)
    private void onScreenChange(@NotNull ScreenChangeEvent.Pre event) {
        Screen next = event.getNewScreen();
        Screen prev = event.getOldScreen();

        if (next == null) {
            if (prev == null) return;

            // A screen closed. We check whether it is a known overlay which double nulls currentScreen
            this.expectingServerFollowUp = isFollowUpScreen(prev);
            if (!this.expectingServerFollowUp) {
                this.lastClosed = this.find(prev).orElse(null);
                this.history.clear(); // context is gone, currentOrNull() now returns null
            }
            this.logHistory("CLOSE");

            return;
        }

        // A real screen is arriving. prev=null means nothing was open before it — either
        // we're starting fresh from the game world, or a server follow-up just arrived.
        if (prev == null && !this.expectingServerFollowUp && !this.history.isEmpty()) {
            this.history.clear();
            this.logHistory("CLEAR");
        }
        this.expectingServerFollowUp = false;
        this.lastClosed = null;

        this.setCurrentScreen(next);
    }

    @Subscription(priority = Priority.LAST)
    private void onScreenChangePost(@NotNull ScreenChangeEvent.Post event) {
        Screen next = event.getNewScreen();
        if (next == null) {
            this.lastClosed = null;

            return;
        }

        if (next instanceof SignEditScreen sign
                && getScreen(SignEditScreen.class).map(active -> active == sign).orElse(false)) {
            ScreenContext context = this.find(sign)
                    .orElseGet(() -> new ScreenContext(sign, matcher.apply(sign).orElse(null)));

            new SignOpenEvent(sign, context).post(BazaarUtils.EVENT_BUS);
        }
    }

    @Subscription(priority = Priority.FIRST)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        ContainerManager.onContainerLoaded(event);

        AbstractContainerScreen<ChestMenu> screen = event.getScreen();
        ScreenType resolved = event.getType().orElse(null);

        if (resolved instanceof BazaarScreenType bst && bst.isEager()) resolved = null;

        int index = this.indexOf(screen);
        if (index < 0) return;

        this.history.set(index, new ScreenContext(screen, resolved));
        this.logHistory("LOADED");
    }

    public void setCurrentScreen(@Nullable Screen screen) {
        if (screen == null) return;

        ScreenContext context = new ScreenContext(screen, matcher.apply(screen).orElse(null));

        // ScreenEvents.AFTER_INIT fires after setScreen — same screen instance arriving twice is a no-op
        // we no longer check for a RETYPE op as the cases were we fall to that are generally ones where
        // we depend on off ContainerQuery, and that solely is handled by #onContainerLoaded
        if (history.peek() != null && history.peek().screen() == screen) return;

        history.push(context);
        logHistory("PUSH");
    }

    public @NotNull Optional<String> currentScreenId() {
        return current().map(ScreenContext::id);
    }

    public @NotNull String getBreadcrumb() {
        return history.toBreadcrumb();
    }

    public boolean isExpectingServerFollowUp() {
        return expectingServerFollowUp;
    }

    public @NotNull Optional<ScreenContext> current() {
        return Optional.ofNullable(history.peek());
    }

    public @Nullable ScreenContext currentOrNull() {
        return current().orElse(null);
    }

    public @NotNull Optional<ScreenContext> getAtDepth(int depth) {
        if (depth < 0 || depth >= history.size()) return Optional.empty();

        return Optional.ofNullable(history.get(depth));
    }

    public @NotNull Optional<ScreenContext> previous() {
        return getAtDepth(1);
    }

    public @NotNull Optional<ScreenContext> find(@Nullable Screen screen) {
        if (screen == null) return Optional.empty();

        Optional<ScreenContext> inHistory = getAtDepth(indexOf(screen));
        if (inHistory.isPresent()) return inHistory;

        if (lastClosed != null && lastClosed.screen() == screen) {
            return Optional.of(lastClosed);
        }

        return Optional.empty();
    }

    public @NotNull Optional<ScreenContext> findBack(@NotNull ScreenType... wanted) {
        for (int i = 1; i < history.size(); i++) {
            ScreenContext ctx = history.get(i);
            if (ctx == null) continue;

            for (ScreenType w : wanted) {
                if (ctx.is(w)) return Optional.of(ctx);
            }
        }

        return Optional.empty();
    }

    public @NotNull List<ScreenContext> getHistorySnapshot() {
        List<ScreenContext> list = new ArrayList<>(history.size());

        for (int i = 0; i < history.size(); i++) list.add(history.get(i));

        return list;
    }

    public boolean isCurrent(@NotNull ScreenType... wanted) {
        return current().map(ctx -> ctx.isAnyOf(wanted)).orElse(false);
    }

    /**
     * Returns true for screens that are known to cause the server to immediately open
     * a follow-up screen after they close, resulting in a prev=null arrival.
     */
    private static boolean isFollowUpScreen(@NotNull Screen screen) {
        return screen instanceof SignEditScreen;
    }

    private void logHistory(@NotNull String trigger) {
        LOG.trace(() -> "[" + trigger.strip() + "] " + history.toBreadcrumb());
    }

    private int indexOf(@Nullable Screen screen) {
        if (screen == null) return -1;

        for (int i = 0; i < history.size(); i++) {
            ScreenContext ctx = history.get(i);

            if (ctx != null && ctx.screen() == screen) return i;
        }

        return -1;
    }

    public static <T extends AbstractContainerMenu> @NotNull Optional<T> getMenu(@NotNull Class<T> type) {
        Minecraft client = Minecraft.getInstance();

        if (client == null || client.player == null) {
            return Optional.empty();
        }

        return type.isInstance(client.player.containerMenu)
                ? Optional.of(type.cast(client.player.containerMenu))
                : Optional.empty();
    }

    public static <T extends Screen> @NotNull Optional<T> getScreen(@NotNull Class<T> type) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.gui == null) {
            return Optional.empty();
        }

        return type.isInstance(client.gui.screen())
                ? Optional.of(type.cast(client.gui.screen()))
                : Optional.empty();
    }

    public static void closeScreen() {
        LOG.debug("Closing GUI");

        if (getScreen(AbstractContainerScreen.class).isEmpty()) {
            LOG.warn("Current screen does not implement HandledScreen");

            return;
        }

        try {
            Minecraft client = Minecraft.getInstance();

            client.execute(ScreenManager::doCloseScreen);
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("close"),
                    "Error closing GUI",
                    exception,
                    ErrorReport.create());
        }
    }

    private static void doCloseScreen() {
        try {
            Minecraft client = Minecraft.getInstance();

            if (client.player == null) {
                LOG.warn("Player is null, cannot close screen");

                return;
            }

            client.player.connection.send(new ServerboundContainerClosePacket(client.player.containerMenu.containerId));
            client.gui.setScreen(null);
            client.player.containerMenu = client.player.inventoryMenu;
        } catch (Exception exception) {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("close_custom"),
                    "Error encountered while closing screen with custom method",
                    exception,
                    ErrorReport.create());
        }
    }
}
