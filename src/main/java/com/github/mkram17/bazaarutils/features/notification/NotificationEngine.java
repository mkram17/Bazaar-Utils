package com.github.mkram17.bazaarutils.features.notification;

import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStopping;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBus;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBusType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationDispatcher;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationRoute;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationSubject;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationTopic;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runtime host wiring {@link NotificationBatchBuffer}, {@link NotificationDispatcher},
 * injected {@link NotificationBus} channels, profile-swap flushes, and client-tick window draining.
 */
@BazaarUtilsModule
public final class NotificationEngine implements OnModuleInit, OnClientStopping {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(NotificationEngine.class);

    private static final State STATE = new State(Clock.systemUTC(), List.of());

    private final @NotNull State state;
    private final @NotNull List<NotificationBus<?>> buses;

    public NotificationEngine(@NotNull List<NotificationBus<?>> buses) {
        this.state = STATE;
        this.buses = List.copyOf(buses);
    }

    NotificationEngine(@NotNull State state) {
        this.state = state;
        this.buses = List.of();
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        state.registerBuses(buses);
        ClientTickEvents.END_CLIENT_TICK.register(client -> state.drainExpired());

        LOG.debug("NotificationEngine initialized — {} buses registered", state.dispatcher().registeredBusTypes().size());
    }

    @Override
    public void onClientStopping(@NotNull Minecraft client) {
        state.clear();
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        state.flushAll();
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public @NotNull List<NotificationBus<?>> buses() {
        return buses;
    }

    public static <S extends NotificationSubject> void submit(
            @NotNull S subject,
            @NotNull NotificationRoute route,
            @NotNull NotificationBatchBuffer.Renderer<S> renderer
    ) {
        STATE.submit(subject, route, renderer);
    }

    public static void evict(
            @NotNull Class<? extends NotificationSubject> subjectType,
            @NotNull Object entityKey,
            @NotNull Predicate<NotificationTopic> topicFilter
    ) {
        STATE.evict(subjectType, entityKey, topicFilter);
    }

    public static void evict(
            @NotNull Class<? extends NotificationSubject> subjectType,
            @NotNull Object entityKey,
            @NotNull Predicate<Object> routeKeyFilter,
            @NotNull Predicate<NotificationTopic> topicFilter
    ) {
        STATE.evict(subjectType, entityKey, routeKeyFilter, topicFilter);
    }

    public static void flushAll() {
        STATE.flushAll();
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("system/notifications", "Notifications");

    @DebugDump
    public static final DebugDumpEntry DUMP = STATE.dumpEntry();

    /**
     * Self-contained notification runtime owning a {@link NotificationBatchBuffer} and
     * {@link NotificationDispatcher} bound to a specific {@link Clock} and set of buses.
     */
    public static final class State {
        private final @NotNull NotificationBatchBuffer buffer;
        private final @NotNull NotificationDispatcher dispatcher;

        public State(@NotNull Clock clock, @NotNull Collection<? extends NotificationBus<?>> buses) {
            this.buffer = new NotificationBatchBuffer(clock);
            this.dispatcher = new NotificationDispatcher(clock);
            this.dispatcher.registerAll(buses);
        }

        public void registerBuses(@NotNull Collection<? extends NotificationBus<?>> buses) {
            dispatcher.registerAll(buses);
        }

        public @NotNull NotificationBatchBuffer buffer() {
            return buffer;
        }

        public @NotNull NotificationDispatcher dispatcher() {
            return dispatcher;
        }

        public <S extends NotificationSubject> void submit(
                @NotNull S subject,
                @NotNull NotificationRoute route,
                @NotNull NotificationBatchBuffer.Renderer<S> renderer
        ) {
            if (!NotificationsConfig.NOTIFICATIONS_TOGGLE || route.enabledBuses().isEmpty()) {
                return;
            }

            runOnClientThread(() -> buffer.submit(subject, route, renderer)
                    .ifPresent(this::dispatchAndTrace));
        }

        public void evict(
                @NotNull Class<? extends NotificationSubject> subjectType,
                @NotNull Object entityKey,
                @NotNull Predicate<NotificationTopic> topicFilter
        ) {
            runOnClientThread(() -> buffer.evict(subjectType, entityKey, topicFilter));
        }

        public void evict(
                @NotNull Class<? extends NotificationSubject> subjectType,
                @NotNull Object entityKey,
                @NotNull Predicate<Object> routeKeyFilter,
                @NotNull Predicate<NotificationTopic> topicFilter
        ) {
            runOnClientThread(() -> buffer.evict(subjectType, entityKey, routeKeyFilter, topicFilter));
        }

        public void flushAll() {
            runOnClientThread(() -> {
                for (NotificationBatchBuffer.ReadyNotification ready : buffer.flushAll()) {
                    dispatchAndTrace(ready);
                }
            });
        }

        private static void runOnClientThread(@NotNull Runnable action) {
            Minecraft client = Minecraft.getInstance();
            if (client == null || client.isSameThread()) {
                action.run();
            } else {
                client.execute(action);
            }
        }

        public void drainExpired() {
            for (NotificationBatchBuffer.ReadyNotification ready : buffer.drainExpired()) {
                dispatchAndTrace(ready);
            }
        }

        public void clear() {
            buffer.clear();
        }

        private void dispatchAndTrace(@NotNull NotificationBatchBuffer.ReadyNotification ready) {
            NotificationDispatcher.Trace trace = dispatcher.dispatch(ready);
            LOG.debug("Dispatched {}", trace);
        }

        public @NotNull DebugDumpEntry dumpEntry() {
            return DebugDumpEntry
                    .live(TOPIC, dump -> {
                        List<NotificationBatchBuffer.Window> activeWindows = buffer.activeWindows();
                        dump.field("Buses", dispatcher.registeredBusTypes().stream()
                                        .map(NotificationBusType::id)
                                        .collect(Collectors.joining(", ")))
                                .field("Active Windows", activeWindows.size())
                                .field("Totals", "dispatched=%d, delivered=%d, skipped=%d, failed=%d, admissionSkipped=%d".formatted(
                                        dispatcher.totalDispatched(),
                                        dispatcher.totalDelivered(),
                                        dispatcher.totalSkipped(),
                                        dispatcher.totalFailed(),
                                        buffer.totalAdmissionSkipped()))
                                .listIfNonEmpty("Active Batch Windows", activeWindows)
                                .listIfNonEmpty("Recent Admission Skips (newest -> oldest)", buffer.recentAdmissionSkips())
                                .list("Recent Dispatches (newest -> oldest)", dispatcher.recentTraces());
                    })
                    .withSubtitle("(last " + NotificationDispatcher.TRACE_HISTORY_CAPACITY + ")");
        }
    }
}
