package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.config.features.notification.NotificationsConfig;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.LateInitModule;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Clock;
import java.util.List;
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

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of(
            DebugDumpTopic.NOTIFICATIONS,
            65,
            NotificationEngine::buildDebugDump
    );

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

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        List<NotificationBatchBuffer.Window> activeWindows = BUFFER.activeWindows();
        List<NotificationDispatcher.Trace> recentTraces = DISPATCHER.recentTraces();

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root(
                "Bazaar Utils - Notifications (last " + NotificationDispatcher.TRACE_HISTORY_CAPACITY + ")"
        );
        root.section("Live Now", live -> live
                .field("registeredBuses", DISPATCHER.registeredBusTypes().stream()
                        .map(NotificationBusType::id)
                        .collect(Collectors.joining(", ")))
                .field("activeWindows", activeWindows.size())
                .field("totalAdmissionSkipped", BUFFER.totalAdmissionSkipped())
                .field("totalDispatched", DISPATCHER.totalDispatched())
                .field("totalDelivered", DISPATCHER.totalDelivered())
                .field("totalSkipped", DISPATCHER.totalSkipped())
                .field("totalFailed", DISPATCHER.totalFailed()));

        if (!activeWindows.isEmpty()) {
            root.list("Active Batch Windows", list -> {
                for (NotificationBatchBuffer.Window window : activeWindows) {
                    list.item(window.describe(), nested -> nested
                            .field("openedAt", TimeUtil.formatTimestampWithAge(window.openedAt().toEpochMilli()))
                            .field("lastUpdatedAt", TimeUtil.formatTimestampWithAge(window.lastUpdatedAt().toEpochMilli()))
                            .field("subjects", window.subjectCount()));
                }
            });
        }

        root.list("Recent Dispatches (newest -> oldest)", list -> {
            if (recentTraces.isEmpty()) {
                list.item("none");
                return;
            }
            for (NotificationDispatcher.Trace trace : recentTraces) {
                list.item("[%s] %s".formatted(
                        TimeUtil.formatTimestampWithAge(trace.dispatchedAt().toEpochMilli()),
                        trace.topic().id()
                ), nested -> {
                    nested.field("batchSize", trace.batchSize())
                            .field("flushReason", trace.flushReason().name().toLowerCase());
                    for (NotificationDispatcher.Trace.BusOutcome outcome : trace.outcomes()) {
                        nested.field(outcome.busType().id(), outcome.describe());
                    }
                });
            }
        });

        return root;
    }
}
