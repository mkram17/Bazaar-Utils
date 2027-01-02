package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.Describable;

import org.jspecify.annotations.NullMarked;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Immutable, type-safe bundle of per-bus payloads rendered for a single or batched notification subject.
 */
@NullMarked
public final class NotificationArtifact implements Describable {
    private final NotificationSubject subject;
    private final int batchSize;
    private final Map<NotificationBusType, BusPayload> payloads;

    private NotificationArtifact(
            NotificationSubject subject,
            int batchSize,
            Map<NotificationBusType, BusPayload> payloads
    ) {
        if (batchSize < 1) throw new IllegalArgumentException("batchSize must be >= 1");

        this.subject = subject;
        this.batchSize = batchSize;
        EnumMap<NotificationBusType, BusPayload> copy = new EnumMap<>(NotificationBusType.class);
        copy.putAll(payloads);
        this.payloads = Collections.unmodifiableMap(copy);
    }

    public static Builder builder(NotificationSubject subject, int batchSize) {
        return new Builder(subject, batchSize);
    }

    public NotificationSubject subject() {
        return subject;
    }

    public int batchSize() {
        return batchSize;
    }

    public boolean isBatched() {
        return batchSize > 1;
    }

    public <P extends BusPayload> Optional<P> payload(BusPayload.Key<P> key) {
        BusPayload raw = payloads.get(key.busType());
        if (raw == null) return Optional.empty();
        return Optional.of(key.payloadType().cast(raw));
    }

    public Set<BusPayload.Key<?>> presentKeys() {
        Set<BusPayload.Key<?>> keys = new LinkedHashSet<>(payloads.size());
        for (NotificationBusType busType : payloads.keySet()) {
            keys.add(BusPayload.Key.forBusType(busType));
        }

        return Collections.unmodifiableSet(keys);
    }

    public boolean isEmpty() {
        return payloads.isEmpty();
    }

    @Override
    public String describe() {
        String buses = payloads.keySet().stream()
                .map(NotificationBusType::id)
                .collect(Collectors.joining(","));
        return subject.topic().id() + "[batch=" + batchSize + ", buses=" + buses + "]";
    }

    public static final class Builder {
        private final NotificationSubject subject;
        private final int batchSize;
        private final Map<NotificationBusType, BusPayload> payloads = new EnumMap<>(NotificationBusType.class);

        private Builder(NotificationSubject subject, int batchSize) {
            this.subject = subject;
            this.batchSize = batchSize;
        }

        public Builder put(BusPayload payload) {
            payloads.put(payload.busType(), payload);
            return this;
        }

        public <P extends BusPayload> Builder put(BusPayload.Key<P> key, P payload) {
            if (payload.key() != key) {
                throw new IllegalArgumentException("Payload key mismatch: expected " + key + ", got " + payload.key());
            }

            payloads.put(key.busType(), payload);

            return this;
        }

        public NotificationArtifact build() {
            return new NotificationArtifact(subject, batchSize, payloads);
        }
    }
}
