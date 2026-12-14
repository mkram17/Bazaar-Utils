package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Immutable routing snapshot compiled from configuration for a single notification rule.
 * Captured when a batch window opens so mid-window config edits never mix old timing with new channels.
 */
public final class NotificationRoute implements Describable {

    /** Immutable batching parameters captured when a notification window opens. */
    public record BatchPolicy(
            boolean enabled,
            @NotNull Duration window,
            @NotNull Duration maxWait,
            int maxBatchSize
    ) implements Describable {
        public BatchPolicy {
            if (window.isNegative()) throw new IllegalArgumentException("window must not be negative");
            if (maxWait.isNegative()) throw new IllegalArgumentException("maxWait must not be negative");
            if (maxBatchSize < 1) throw new IllegalArgumentException("maxBatchSize must be >= 1");
            if (enabled) {
                if (maxBatchSize == 1 || (window.isZero() && maxWait.isZero())) {
                    enabled = false;
                    window = Duration.ZERO;
                    maxWait = Duration.ZERO;
                    maxBatchSize = 1;
                } else if (maxWait.compareTo(window) < 0) {
                    maxWait = window;
                }
            }
        }

        public static @NotNull BatchPolicy immediate() {
            return new BatchPolicy(false, Duration.ZERO, Duration.ZERO, 1);
        }

        public static @NotNull BatchPolicy windowed(
                @NotNull Duration window,
                @NotNull Duration maxWait,
                int maxBatchSize
        ) {
            return new BatchPolicy(true, window, maxWait, maxBatchSize);
        }

        @Override
        public @NotNull String describe() {
            if (!enabled) return "immediate";
            return "windowed(window=" + window.toMillis() + "ms, maxWait=" + maxWait.toMillis() + "ms, maxBatch=" + maxBatchSize + ")";
        }
    }

    private final @NotNull NotificationTopic topic;
    private final @NotNull Object routeKey;
    private final @NotNull BatchPolicy batchPolicy;
    private final @NotNull Set<NotificationBusType> enabledBuses;
    private final @NotNull NotificationCondition<BusPayload> routeCondition;
    private final @NotNull Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions;

    private NotificationRoute(
            @NotNull NotificationTopic topic,
            @NotNull Object routeKey,
            @NotNull BatchPolicy batchPolicy,
            @NotNull Set<NotificationBusType> enabledBuses,
            @NotNull NotificationCondition<BusPayload> routeCondition,
            @NotNull Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions
    ) {
        this.topic = topic;
        this.routeKey = routeKey;
        this.batchPolicy = batchPolicy;
        EnumSet<NotificationBusType> copy = EnumSet.noneOf(NotificationBusType.class);
        copy.addAll(enabledBuses);
        this.enabledBuses = Collections.unmodifiableSet(copy);
        this.routeCondition = routeCondition;
        this.busConditions = Collections.unmodifiableMap(new LinkedHashMap<>(busConditions));
    }

    public static @NotNull Builder builder(@NotNull NotificationTopic topic) {
        return new Builder(topic);
    }

    public @NotNull NotificationTopic topic() {
        return topic;
    }

    /**
     * Routing identity isolating independent rules targeting the same topic in {@link NotificationBatchBuffer}.
     * Defaults to {@link #topic()} when a single route owns the topic.
     */
    public @NotNull Object routeKey() {
        return routeKey;
    }

    public @NotNull BatchPolicy batchPolicy() {
        return batchPolicy;
    }

    public @NotNull Set<NotificationBusType> enabledBuses() {
        return enabledBuses;
    }

    public boolean isBusEnabled(@NotNull NotificationBusType busType) {
        return enabledBuses.contains(busType);
    }

    public @NotNull NotificationCondition<BusPayload> routeCondition() {
        return routeCondition;
    }

    @SuppressWarnings("unchecked")
    public <P extends BusPayload> @NotNull NotificationCondition<P> busConditionFor(@NotNull BusPayload.Key<P> key) {
        NotificationCondition<P> busSpecific = (NotificationCondition<P>) busConditions.get(key);
        return busSpecific == null ? NotificationCondition.always() : busSpecific;
    }

    public <P extends BusPayload> @NotNull NotificationCondition<P> conditionFor(@NotNull BusPayload.Key<P> key) {
        NotificationCondition<P> base = routeCondition.narrow();
        return base.and(busConditionFor(key));
    }

    @Override
    public @NotNull String describe() {
        String buses = enabledBuses.stream()
                .map(NotificationBusType::id)
                .collect(Collectors.joining(","));
        return topic.id() + "[" + batchPolicy.describe() + ", buses=" + buses + "]";
    }

    public static final class Builder {
        private final @NotNull NotificationTopic topic;
        private @NotNull Object routeKey;
        private @NotNull BatchPolicy batchPolicy = BatchPolicy.immediate();
        private final @NotNull EnumSet<NotificationBusType> enabledBuses = EnumSet.noneOf(NotificationBusType.class);
        private @NotNull NotificationCondition<BusPayload> routeCondition;
        private final @NotNull Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions = new LinkedHashMap<>();

        private Builder(@NotNull NotificationTopic topic) {
            this.topic = topic;
            this.routeKey = topic;
            this.routeCondition = topic.condition();
        }

        public @NotNull Builder routeKey(@NotNull Object routeKey) {
            this.routeKey = routeKey;
            return this;
        }

        public @NotNull Builder batchPolicy(@NotNull BatchPolicy policy) {
            this.batchPolicy = policy;
            return this;
        }

        public @NotNull Builder enableBus(@NotNull NotificationBusType busType) {
            this.enabledBuses.add(busType);
            return this;
        }

        public @NotNull Builder enableBuses(@NotNull Set<NotificationBusType> busTypes) {
            this.enabledBuses.addAll(busTypes);
            return this;
        }

        public @NotNull Builder routeCondition(@NotNull NotificationCondition<BusPayload> condition) {
            this.routeCondition = this.routeCondition.and(condition);
            return this;
        }

        @SuppressWarnings("unchecked")
        public <P extends BusPayload> @NotNull Builder busCondition(
                @NotNull BusPayload.Key<P> key,
                @NotNull NotificationCondition<P> condition
        ) {
            NotificationCondition<P> existing = (NotificationCondition<P>) this.busConditions.get(key);
            this.busConditions.put(key, existing == null ? condition : existing.and(condition));
            return this;
        }

        public @NotNull NotificationRoute build() {
            return new NotificationRoute(topic, routeKey, batchPolicy, enabledBuses, routeCondition, busConditions);
        }
    }
}
