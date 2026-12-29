package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

/**
 * Evaluates route and bus {@link NotificationCondition}s and delivers payloads to each enabled {@link NotificationBus}.
 * Bus lookup is lock-free via copy-on-write snapshot; failures in one bus never block remaining buses.
 */
public final class NotificationDispatcher {
    public static final int TRACE_HISTORY_CAPACITY = 64;
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(NotificationDispatcher.class);
    private final @NotNull ErrorSource.Scope errors =
            ErrorSource.scopeIds("notifications/dispatcher", DebugDumpTopic.id("system/notifications"));

    /** Immutable audit record for a single {@link NotificationArtifact} dispatch pass. */
    public record Trace(
            @NotNull Instant dispatchedAt,
            @NotNull NotificationTopic topic,
            @NotNull NotificationBatchBuffer.FlushReason flushReason,
            int batchSize,
            @NotNull List<BusOutcome> outcomes
    ) implements Describable, Debuggable.Item {
        public enum OutcomeStatus implements StringRepresentable {
            DELIVERED,
            SKIPPED_CONDITION,
            SKIPPED_NO_PAYLOAD,
            SKIPPED_NO_BUS,
            FAILED;

            private final @NotNull String serializedName = name().toLowerCase(Locale.ROOT);

            @Override
            public @NotNull String getSerializedName() {
                return serializedName;
            }
        }

        public record BusOutcome(
                @NotNull NotificationBusType busType,
                @NotNull OutcomeStatus status,
                @Nullable String detail
        ) implements Describable {
            @Override
            public @NotNull String describe() {
                String base = status.getSerializedName();
                if (detail == null || detail.isBlank()) {
                    return base;
                }
                return base + "(" + detail + ")";
            }
        }

        public Trace {
            outcomes = List.copyOf(outcomes);
        }

        @Override
        public @NotNull String describe() {
            String summary = outcomes.stream()
                    .map(outcome -> outcome.busType().id() + "=" + outcome.describe())
                    .collect(Collectors.joining(", "));
            return topic.id() + "[batch=" + batchSize + ", flush=" + flushReason.getSerializedName() + "] -> " + summary;
        }

        @Override
        public @NotNull Object debugHeader() {
            return "[%s] %s".formatted(TimeUtil.formatTimestampWithAge(dispatchedAt.toEpochMilli()), topic.id());
        }

        @Override
        public void writeDebug(@NotNull DebugBuilder item) {
            item.field("batchSize", batchSize)
                    .field("flushReason", flushReason);
            for (BusOutcome outcome : outcomes) {
                item.field(outcome.busType().id(), outcome.describe());
            }
        }
    }

    private final @NotNull Clock clock;
    private volatile @NotNull Map<NotificationBusType, NotificationBus<?>> buses = Map.of();
    private final @NotNull BoundedHistory<Trace> traceHistory = new BoundedHistory<>(TRACE_HISTORY_CAPACITY);

    private final AtomicLong totalDispatched = new AtomicLong();
    private final AtomicLong totalDelivered = new AtomicLong();
    private final AtomicLong totalSkipped = new AtomicLong();
    private final AtomicLong totalFailed = new AtomicLong();

    public NotificationDispatcher(@NotNull Clock clock) {
        this.clock = clock;
    }

    public synchronized void register(@NotNull NotificationBus<?> bus) {
        NotificationBus<?> previous = buses.get(bus.type());
        if (previous != null) {
            PlayerChat.errorSilent(
                    LOG,
                    errors.of("bus_duplicate").with(bus.type()),
                    "Duplicate NotificationBus for " + bus.type().id()
                            + ": keeping " + previous.getClass().getSimpleName()
                            + ", ignoring " + bus.getClass().getSimpleName(),
                    null,
                    ErrorReport.create()
                            .field("busType", bus.type().id())
                            .field("existing", previous.getClass().getSimpleName())
                            .field("ignored", bus.getClass().getSimpleName()));
            return;
        }

        EnumMap<NotificationBusType, NotificationBus<?>> updated = new EnumMap<>(NotificationBusType.class);
        updated.putAll(buses);
        updated.put(bus.type(), bus);
        buses = Collections.unmodifiableMap(updated);
    }

    public synchronized void registerAll(@NotNull Collection<? extends NotificationBus<?>> toRegister) {
        for (NotificationBus<?> bus : toRegister) {
            register(bus);
        }
    }

    public @NotNull Set<NotificationBusType> registeredBusTypes() {
        return Set.copyOf(buses.keySet());
    }

    public @NotNull Trace dispatch(@NotNull NotificationBatchBuffer.ReadyNotification ready) {
        return dispatch(ready.artifact(), ready.route(), ready.reason());
    }

    public @NotNull Trace dispatch(
            @NotNull NotificationArtifact artifact,
            @NotNull NotificationRoute route,
            @NotNull NotificationBatchBuffer.FlushReason flushReason
    ) {
        NotificationSubject subject = artifact.subject();
        Map<NotificationBusType, Trace.BusOutcome> outcomeByBus = new EnumMap<>(NotificationBusType.class);

        NotificationCondition<BusPayload> routeCondition = route.routeCondition();
        if (!routeCondition.testSubject(subject)) {
            String reason = routeCondition.describe();
            for (NotificationBusType busType : route.enabledBuses()) {
                totalSkipped.incrementAndGet();
                outcomeByBus.put(busType, new Trace.BusOutcome(busType, Trace.OutcomeStatus.SKIPPED_CONDITION, reason));
            }
        } else {
            Map<NotificationBusType, NotificationBus<?>> snapshot = buses;
            boolean soundDelivered = false;
            if (route.isBusEnabled(NotificationBusType.SOUND)) {
                Trace.BusOutcome soundOutcome = dispatchBusType(NotificationBusType.SOUND, snapshot, artifact, route, false);
                outcomeByBus.put(NotificationBusType.SOUND, soundOutcome);
                soundDelivered = soundOutcome.status() == Trace.OutcomeStatus.DELIVERED;
            }
            for (NotificationBusType busType : route.enabledBuses()) {
                if (busType == NotificationBusType.SOUND) {
                    continue;
                }
                outcomeByBus.put(busType, dispatchBusType(busType, snapshot, artifact, route, soundDelivered));
            }
        }

        totalDispatched.incrementAndGet();
        Trace trace = new Trace(
                clock.instant(),
                subject.topic(),
                flushReason,
                artifact.batchSize(),
                List.copyOf(outcomeByBus.values())
        );
        traceHistory.record(trace);
        return trace;
    }

    private @NotNull Trace.BusOutcome dispatchBusType(
            @NotNull NotificationBusType busType,
            @NotNull Map<NotificationBusType, NotificationBus<?>> snapshot,
            @NotNull NotificationArtifact artifact,
            @NotNull NotificationRoute route,
            boolean soundDelivered
    ) {
        NotificationBus<?> bus = snapshot.get(busType);
        if (bus == null) {
            totalSkipped.incrementAndGet();
            return new Trace.BusOutcome(busType, Trace.OutcomeStatus.SKIPPED_NO_BUS, "unregistered");
        }
        return dispatchToBus(bus, artifact, route, soundDelivered);
    }

    private <P extends BusPayload> @NotNull Trace.BusOutcome dispatchToBus(
            @NotNull NotificationBus<P> bus,
            @NotNull NotificationArtifact artifact,
            @NotNull NotificationRoute route,
            boolean soundDelivered
    ) {
        Optional<P> payloadOpt = artifact.payload(bus.payloadKey());
        if (payloadOpt.isEmpty()) {
            totalSkipped.incrementAndGet();
            return new Trace.BusOutcome(bus.type(), Trace.OutcomeStatus.SKIPPED_NO_PAYLOAD, null);
        }

        NotificationSubject subject = artifact.subject();
        P payload = payloadOpt.get();

        NotificationCondition<P> busRouteCondition = route.busConditionFor(bus.payloadKey());
        if (!busRouteCondition.test(subject, payload)) {
            totalSkipped.incrementAndGet();
            return new Trace.BusOutcome(bus.type(), Trace.OutcomeStatus.SKIPPED_CONDITION, busRouteCondition.describe());
        }

        NotificationCondition<P> busCondition = bus.condition();
        if (!busCondition.test(subject, payload)) {
            totalSkipped.incrementAndGet();
            return new Trace.BusOutcome(bus.type(), Trace.OutcomeStatus.SKIPPED_CONDITION, busCondition.describe());
        }

        if (!payload.isDeliverable()) {
            totalSkipped.incrementAndGet();
            return new Trace.BusOutcome(bus.type(), Trace.OutcomeStatus.SKIPPED_CONDITION, "PayloadNotDeliverable");
        }

        P effectivePayload = suppressToastSoundIfDelivered(payload, soundDelivered);

        try {
            bus.deliver(subject, effectivePayload);
            totalDelivered.incrementAndGet();
            return new Trace.BusOutcome(bus.type(), Trace.OutcomeStatus.DELIVERED, effectivePayload.describe());
        } catch (Exception exception) {
            totalFailed.incrementAndGet();
            PlayerChat.error(
                    LOG,
                    errors.of("bus_deliver").with(bus.type()),
                    "Notification bus " + bus.type().id() + " failed for " + subject.describe(),
                    exception,
                    ErrorReport.create()
                            .field("busType", bus.type().id())
                            .field("topic", subject.topic().id())
                            .field("subject", subject.describe()));
            return new Trace.BusOutcome(
                    bus.type(),
                    Trace.OutcomeStatus.FAILED,
                    Describable.formatThrowable(exception)
            );
        }
    }

    @SuppressWarnings("unchecked")
    private static <P extends BusPayload> @NotNull P suppressToastSoundIfDelivered(
            @NotNull P payload,
            boolean soundDelivered
    ) {
        if (soundDelivered && payload instanceof BusPayload.Toast(var toast) && toast.playVanillaSound()) {
            return (P) new BusPayload.Toast(toast.withVanillaSound(false));
        }
        return payload;
    }

    public @NotNull List<Trace> recentTraces() {
        return traceHistory.snapshot();
    }

    public long totalDispatched() {
        return totalDispatched.get();
    }

    public long totalDelivered() {
        return totalDelivered.get();
    }

    public long totalSkipped() {
        return totalSkipped.get();
    }

    public long totalFailed() {
        return totalFailed.get();
    }
}
