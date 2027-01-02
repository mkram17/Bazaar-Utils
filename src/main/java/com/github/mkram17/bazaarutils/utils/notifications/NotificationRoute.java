package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;

import org.jspecify.annotations.NullMarked;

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
@NullMarked
public final class NotificationRoute implements Describable {

    /** Immutable batching parameters captured when a notification window opens. */
    public record BatchPolicy(
            boolean enabled,
            Duration window,
            Duration maxWait,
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

        public static BatchPolicy immediate() {
            return new BatchPolicy(false, Duration.ZERO, Duration.ZERO, 1);
        }

        public static BatchPolicy windowed(
                Duration window,
                Duration maxWait,
                int maxBatchSize
        ) {
            return new BatchPolicy(true, window, maxWait, maxBatchSize);
        }

        @Override
        public String describe() {
            if (!enabled) return "immediate";
            return "windowed(window=" + window.toMillis() + "ms, maxWait=" + maxWait.toMillis() + "ms, maxBatch=" + maxBatchSize + ")";
        }
    }

    private final NotificationTopic topic;
    private final Object routeKey;
    private final BatchPolicy batchPolicy;
    private final Set<NotificationBusType> enabledBuses;
    private final NotificationCondition<BusPayload> routeCondition;
    private final Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions;

    private NotificationRoute(
            NotificationTopic topic,
            Object routeKey,
            BatchPolicy batchPolicy,
            Set<NotificationBusType> enabledBuses,
            NotificationCondition<BusPayload> routeCondition,
            Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions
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

    public static Builder builder(NotificationTopic topic) {
        return new Builder(topic);
    }

    public NotificationTopic topic() {
        return topic;
    }

    /**
     * Routing identity isolating independent rules targeting the same topic in {@link NotificationBatchBuffer}.
     * Defaults to {@link #topic()} when a single route owns the topic.
     */
    public Object routeKey() {
        return routeKey;
    }

    public BatchPolicy batchPolicy() {
        return batchPolicy;
    }

    public Set<NotificationBusType> enabledBuses() {
        return enabledBuses;
    }

    public boolean isBusEnabled(NotificationBusType busType) {
        return enabledBuses.contains(busType);
    }

    public NotificationCondition<BusPayload> routeCondition() {
        return routeCondition;
    }

    @SuppressWarnings("unchecked")
    public <P extends BusPayload> NotificationCondition<P> busConditionFor(BusPayload.Key<P> key) {
        NotificationCondition<P> busSpecific = (NotificationCondition<P>) busConditions.get(key);
        return busSpecific == null ? NotificationCondition.always() : busSpecific;
    }

    public <P extends BusPayload> NotificationCondition<P> conditionFor(BusPayload.Key<P> key) {
        NotificationCondition<P> base = routeCondition.narrow();
        return base.and(busConditionFor(key));
    }

    @Override
    public String describe() {
        String buses = enabledBuses.stream()
                .map(NotificationBusType::id)
                .collect(Collectors.joining(","));
        return topic.id() + "[" + batchPolicy.describe() + ", buses=" + buses + "]";
    }

    public static final class Builder {
        private final NotificationTopic topic;
        private Object routeKey;
        private BatchPolicy batchPolicy = BatchPolicy.immediate();
        private final EnumSet<NotificationBusType> enabledBuses = EnumSet.noneOf(NotificationBusType.class);
        private NotificationCondition<BusPayload> routeCondition;
        private final Map<BusPayload.Key<?>, NotificationCondition<?>> busConditions = new LinkedHashMap<>();

        private Builder(NotificationTopic topic) {
            this.topic = topic;
            this.routeKey = topic;
            this.routeCondition = topic.condition();
        }

        public Builder routeKey(Object routeKey) {
            this.routeKey = routeKey;
            return this;
        }

        public Builder batchPolicy(BatchPolicy policy) {
            this.batchPolicy = policy;
            return this;
        }

        public Builder enableBus(NotificationBusType busType) {
            this.enabledBuses.add(busType);
            return this;
        }

        public Builder enableBuses(Set<NotificationBusType> busTypes) {
            this.enabledBuses.addAll(busTypes);
            return this;
        }

        public Builder routeCondition(NotificationCondition<BusPayload> condition) {
            this.routeCondition = this.routeCondition.and(condition);
            return this;
        }

        @SuppressWarnings("unchecked")
        public <P extends BusPayload> Builder busCondition(
                BusPayload.Key<P> key,
                NotificationCondition<P> condition
        ) {
            NotificationCondition<P> existing = (NotificationCondition<P>) this.busConditions.get(key);
            this.busConditions.put(key, existing == null ? condition : existing.and(condition));

            return this;
        }

        public NotificationRoute build() {
            return new NotificationRoute(topic, routeKey, batchPolicy, enabledBuses, routeCondition, busConditions);
        }
    }
}
