package com.github.mkram17.bazaarutils.features.notification;

import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.annotations.modules.LateInitModule;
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
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Clock;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runtime host wiring {@link NotificationBatchBuffer}, {@link NotificationDispatcher},
 * built-in {@link NotificationBus}es, profile-swap flushes, and client-tick window draining.
 */
@LateInitModule
public final class NotificationEngine extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(NotificationEngine.class);

    private static final Clock CLOCK = Clock.systemUTC();
    private static final NotificationBatchBuffer BUFFER = new NotificationBatchBuffer(CLOCK);
    private static final NotificationDispatcher DISPATCHER = new NotificationDispatcher(CLOCK);

    public NotificationEngine() {
        DISPATCHER.registerAll(NotificationBus.builtIn());
        LOG.debug("NotificationEngine initialized — {} buses registered", DISPATCHER.registeredBusTypes().size());
    }

    @Override
    protected void registerFabricEvents() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> drainExpiredOnClientThread());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> BUFFER.clear());
    }

    @Subscription
    public void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        flushAll();
    }

    public static <S extends NotificationSubject> void submit(
            @NotNull S subject,
            @NotNull NotificationRoute route,
            @NotNull NotificationBatchBuffer.Renderer<S> renderer
    ) {
        if (!NotificationsConfig.NOTIFICATIONS_TOGGLE || route.enabledBuses().isEmpty()) {
            return;
        }

        runOnClientThread(() -> BUFFER.submit(subject, route, renderer)
                .ifPresent(NotificationEngine::dispatchAndTrace));
    }

    public static void evict(
            @NotNull Class<? extends NotificationSubject> subjectType,
            @NotNull Object entityKey,
            @NotNull Predicate<NotificationTopic> topicFilter
    ) {
        runOnClientThread(() -> BUFFER.evict(subjectType, entityKey, topicFilter));
    }

    public static void evict(
            @NotNull Class<? extends NotificationSubject> subjectType,
            @NotNull Object entityKey,
            @NotNull Predicate<Object> routeKeyFilter,
            @NotNull Predicate<NotificationTopic> topicFilter
    ) {
        runOnClientThread(() -> BUFFER.evict(subjectType, entityKey, routeKeyFilter, topicFilter));
    }

    public static void flushAll() {
        runOnClientThread(() -> {
            for (NotificationBatchBuffer.ReadyNotification ready : BUFFER.flushAll()) {
                dispatchAndTrace(ready);
            }
        });
    }

    private static void drainExpiredOnClientThread() {
        for (NotificationBatchBuffer.ReadyNotification ready : BUFFER.drainExpired()) {
            dispatchAndTrace(ready);
        }
    }

    private static void runOnClientThread(@NotNull Runnable action) {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.isSameThread()) {
            action.run();
        } else {
            client.execute(action);
        }
    }

    private static void dispatchAndTrace(@NotNull NotificationBatchBuffer.ReadyNotification ready) {
        NotificationDispatcher.Trace trace = DISPATCHER.dispatch(ready);
        LOG.debug("Dispatched {}", trace);
    }

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpTopic.NOTIFICATIONS.live(
            DebugDumpTopic.NOTIFICATIONS.documentTitle() + " (last " + NotificationDispatcher.TRACE_HISTORY_CAPACITY + ")",
            dump -> {
                List<NotificationBatchBuffer.Window> activeWindows = BUFFER.activeWindows();
                dump.field("Buses", DISPATCHER.registeredBusTypes().stream()
                        .map(NotificationBusType::id)
                        .collect(Collectors.joining(", ")));
                dump.field("Active Windows", activeWindows.size());
                dump.field("Totals", "dispatched=%d, delivered=%d, skipped=%d, failed=%d, admissionSkipped=%d".formatted(
                        DISPATCHER.totalDispatched(),
                        DISPATCHER.totalDelivered(),
                        DISPATCHER.totalSkipped(),
                        DISPATCHER.totalFailed(),
                        BUFFER.totalAdmissionSkipped()));

                if (!activeWindows.isEmpty()) {
                    dump.list("Active Batch Windows", activeWindows, (list, window) ->
                            list.item(window.describe(), item -> {
                                item.field("openedAt", TimeUtil.formatTimestampWithAge(window.openedAt().toEpochMilli()));
                                item.field("lastUpdatedAt", TimeUtil.formatTimestampWithAge(window.lastUpdatedAt().toEpochMilli()));
                                item.field("subjects", window.subjectCount());
                            }));
                }

                dump.list("Recent Dispatches (newest -> oldest)", DISPATCHER.recentTraces(), (list, trace) -> {
                    String header = "[%s] %s".formatted(
                            TimeUtil.formatTimestampWithAge(trace.dispatchedAt().toEpochMilli()),
                            trace.topic().id());
                    list.item(header, item -> {
                        item.field("batchSize", trace.batchSize());
                        item.field("flushReason", trace.flushReason().name().toLowerCase());
                        for (NotificationDispatcher.Trace.BusOutcome outcome : trace.outcomes()) {
                            item.field(outcome.busType().id(), outcome.describe());
                        }
                    });
                });
            }
    );
}
