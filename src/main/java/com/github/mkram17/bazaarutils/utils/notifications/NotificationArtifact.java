package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.utils.Describable;
import org.jetbrains.annotations.NotNull;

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
public final class NotificationArtifact implements Describable {
    private final @NotNull NotificationSubject subject;
    private final int batchSize;
    private final @NotNull Map<NotificationBusType, BusPayload> payloads;

    private NotificationArtifact(
            @NotNull NotificationSubject subject,
            int batchSize,
            @NotNull Map<NotificationBusType, BusPayload> payloads
    ) {
        if (batchSize < 1) throw new IllegalArgumentException("batchSize must be >= 1");
        this.subject = subject;
        this.batchSize = batchSize;
        EnumMap<NotificationBusType, BusPayload> copy = new EnumMap<>(NotificationBusType.class);
        copy.putAll(payloads);
        this.payloads = Collections.unmodifiableMap(copy);
    }

    public static @NotNull Builder builder(@NotNull NotificationSubject subject, int batchSize) {
        return new Builder(subject, batchSize);
    }

    public @NotNull NotificationSubject subject() {
        return subject;
    }

    public int batchSize() {
        return batchSize;
    }

    public boolean isBatched() {
        return batchSize > 1;
    }

    public <P extends BusPayload> @NotNull Optional<P> payload(@NotNull BusPayload.Key<P> key) {
        BusPayload raw = payloads.get(key.busType());
        if (raw == null) return Optional.empty();
        return Optional.of(key.payloadType().cast(raw));
    }

    public @NotNull Set<BusPayload.Key<?>> presentKeys() {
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
    public @NotNull String describe() {
        String buses = payloads.keySet().stream()
                .map(NotificationBusType::id)
                .collect(Collectors.joining(","));
        return subject.topic().id() + "[batch=" + batchSize + ", buses=" + buses + "]";
    }

    public static final class Builder {
        private final @NotNull NotificationSubject subject;
        private final int batchSize;
        private final @NotNull Map<NotificationBusType, BusPayload> payloads = new EnumMap<>(NotificationBusType.class);

        private Builder(@NotNull NotificationSubject subject, int batchSize) {
            this.subject = subject;
            this.batchSize = batchSize;
        }

        public @NotNull Builder put(@NotNull BusPayload payload) {
            payloads.put(payload.busType(), payload);
            return this;
        }

        public <P extends BusPayload> @NotNull Builder put(@NotNull BusPayload.Key<P> key, @NotNull P payload) {
            if (payload.key() != key) {
                throw new IllegalArgumentException("Payload key mismatch: expected " + key + ", got " + payload.key());
            }
            payloads.put(key.busType(), payload);
            return this;
        }

        public @NotNull NotificationArtifact build() {
            return new NotificationArtifact(subject, batchSize, payloads);
        }
    }
}
