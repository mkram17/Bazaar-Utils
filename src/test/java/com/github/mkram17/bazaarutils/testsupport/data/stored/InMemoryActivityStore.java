package com.github.mkram17.bazaarutils.testsupport.data.stored;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityFold;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.BazaarActivityStorage;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityPrunedEvent;
import com.github.mkram17.bazaarutils.testsupport.FixtureCleanup;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.utils.TimeUtil;

import com.google.common.collect.ImmutableMap;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * In-memory fake backing {@link BazaarActivityStorage} for isolated tests.
 *
 * <p>Supports both imperative {@code try (var store = new InMemoryActivityStore())} usage and
 * declarative JUnit 5 {@code @RegisterExtension} usage via {@link #extension()}. Prune events
 * are posted directly onto {@link BazaarUtils#EVENT_BUS} so {@code TestEventBusFixture} captures
 * them natively.
 */
public final class InMemoryActivityStore implements AutoCloseable, BeforeEachCallback, AfterEachCallback {
    private static final Duration DEFAULT_RETENTION = Duration.ofDays(14);

    private final @NotNull MutableClock clock;
    private final @NotNull Map<ProfileKey, LinkedHashMap<UUID, BazaarActivityRecord>> recordsByProfile =
            new LinkedHashMap<>();
    private final @NotNull GenerationKeyed.Counter generation = GenerationKeyed.counter();
    private final @NotNull AtomicLong version = new AtomicLong(0L);

    private @NotNull Duration retention;
    private @Nullable MockedStatic<BazaarActivityStorage> activityStorageMock;

    public InMemoryActivityStore(@NotNull MutableClock clock, @NotNull Duration retention) {
        this(clock, retention, true);
    }

    public InMemoryActivityStore() {
        this(MutableClock.at(Instant.now()), DEFAULT_RETENTION, true);
    }

    private InMemoryActivityStore(@NotNull MutableClock clock, @NotNull Duration retention, boolean startImmediately) {
        this.clock = clock;
        this.retention = retention;
        if (startImmediately) {
            start();
        }
    }

    public static @NotNull InMemoryActivityStore extension() {
        return new InMemoryActivityStore(MutableClock.at(Instant.now()), DEFAULT_RETENTION, false);
    }

    public static @NotNull InMemoryActivityStore extension(@NotNull MutableClock clock, @NotNull Duration retention) {
        return new InMemoryActivityStore(clock, retention, false);
    }

    // ── Public API ────────────────────────────────────────────────────────────

    public void start() {
        if (activityStorageMock != null) return;

        MockedStatic<BazaarActivityStorage> mock = Mockito.mockStatic(
                BazaarActivityStorage.class,
                Mockito.withSettings().strictness(Strictness.LENIENT));
        this.activityStorageMock = mock;
        try {
            mock.when(BazaarActivityStorage::generation)
                    .thenAnswer(invocation -> Generation.of(generation));
            mock.when(BazaarActivityStorage::retentionCutoffMs)
                    .thenAnswer(invocation -> retentionCutoffMs());
            mock.when(() -> BazaarActivityStorage.all(Mockito.any()))
                    .thenAnswer(invocation -> all(invocation.getArgument(0, ProfileKey.class)));
            mock.when(() -> BazaarActivityStorage.peekAll(Mockito.any()))
                    .thenAnswer(invocation -> all(invocation.getArgument(0, ProfileKey.class)));
            mock.when(() -> BazaarActivityStorage.peekWithinCurrentMarketDay(Mockito.any()))
                    .thenAnswer(invocation -> withinCurrentMarketDay(invocation.getArgument(0, ProfileKey.class)));
            mock.when(() -> BazaarActivityStorage.peekWithinCurrentMarketDay(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> withinCurrentMarketDay(
                            invocation.getArgument(0, ProfileKey.class),
                            invocation.getArgument(1, Instant.class)));
            mock.when(() -> BazaarActivityStorage.find(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> find(
                            invocation.getArgument(0, ProfileKey.class),
                            invocation.getArgument(1, UUID.class)
                    ));
            mock.when(() -> BazaarActivityStorage.stream(Mockito.any()))
                    .thenAnswer(invocation -> stream(invocation.getArgument(0, ProfileKey.class)));
            mock.when(() -> BazaarActivityStorage.within(Mockito.any(), Mockito.anyLong()))
                    .thenAnswer(invocation -> within(
                            invocation.getArgument(0, ProfileKey.class),
                            invocation.getArgument(1, Long.class)
                    ));
            mock.when(() -> BazaarActivityStorage.withinCurrentMarketDay(Mockito.any()))
                    .thenAnswer(invocation -> withinCurrentMarketDay(invocation.getArgument(0, ProfileKey.class)));
            mock.when(() -> BazaarActivityStorage.fold(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> {
                        ProfileKey profileKey = invocation.getArgument(0, ProfileKey.class);
                        BazaarActivityFold<?> fold = invocation.getArgument(1, BazaarActivityFold.class);

                        return fold.apply(stream(profileKey));
                    });
            mock.when(() -> BazaarActivityStorage.foldToday(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> {
                        ProfileKey profileKey = invocation.getArgument(0, ProfileKey.class);
                        BazaarActivityFold<?> fold = invocation.getArgument(1, BazaarActivityFold.class);

                        return fold.apply(withinCurrentMarketDay(profileKey));
                    });
            mock.when(BazaarActivityStorage::knownProfiles)
                    .thenAnswer(invocation -> Set.copyOf(recordsByProfile.keySet()));
            mock.when(() -> BazaarActivityStorage.apply(Mockito.any(), Mockito.any()))
                    .thenAnswer(invocation -> commit(
                            invocation.getArgument(0, ProfileKey.class),
                            invocation.getArgument(1, BazaarActivityStorage.ActivityOp.class)
                    ).snapshot());
            mock.when(() -> BazaarActivityStorage.clear(Mockito.any()))
                    .thenAnswer(invocation -> commit(
                            invocation.getArgument(0, ProfileKey.class),
                            BazaarActivityStorage.ActivityOp.clear()
                    ).removedCount());
            mock.when(() -> BazaarActivityStorage.pruneByRetention(Mockito.any()))
                    .thenAnswer(invocation -> commit(
                            invocation.getArgument(0, ProfileKey.class),
                            BazaarActivityStorage.ActivityOp.noop()
                    ).removedCount());
        } catch (Throwable failure) {
            this.activityStorageMock = null;
            if (!mock.isClosed()) {
                mock.close();
            }

            throw failure;
        }
    }

    public @NotNull MutableClock clock() {
        return clock;
    }

    public @NotNull InMemoryActivityStore withRetention(@NotNull Duration retention) {
        this.retention = retention;
        return this;
    }

    public @NotNull InMemoryActivityStore seed(@NotNull ProfileKey key, @NotNull BazaarActivityRecord... records) {
        return seed(key, List.of(records));
    }

    public @NotNull InMemoryActivityStore seed(@NotNull ProfileKey key, @NotNull List<BazaarActivityRecord> records) {
        LinkedHashMap<UUID, BazaarActivityRecord> map =
                recordsByProfile.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        for (BazaarActivityRecord record : records) {
            map.put(record.id(), record);
        }

        version.incrementAndGet();
        generation.bump();

        return this;
    }

    public @NotNull List<BazaarActivityRecord> records(@NotNull ProfileKey key) {
        return List.copyOf(recordsByProfile.getOrDefault(key, new LinkedHashMap<>()).values());
    }

    public @NotNull List<BazaarActivityRecord> all(@NotNull ProfileKey key) {
        long cutoffMs = retentionCutoffMs();
        return recordsByProfile.getOrDefault(key, new LinkedHashMap<>()).values().stream()
                .filter(record -> record.recordedAt() >= cutoffMs)
                .toList();
    }

    public @NotNull Optional<BazaarActivityRecord> find(@NotNull ProfileKey key, @NotNull UUID id) {
        long cutoffMs = retentionCutoffMs();
        LinkedHashMap<UUID, BazaarActivityRecord> map = recordsByProfile.get(key);
        if (map == null) return Optional.empty();

        BazaarActivityRecord record = map.get(id);

        return record != null && record.recordedAt() >= cutoffMs ? Optional.of(record) : Optional.empty();
    }

    public long version() {
        return version.get();
    }

    public @NotNull InMemoryActivityStore clear() {
        recordsByProfile.clear();
        generation.bump();

        return this;
    }

    // ── JUnit Callbacks ───────────────────────────────────────────────────────

    @Override
    public void beforeEach(ExtensionContext context) {
        clear();
        start();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        close();
    }

    @Override
    public void close() {
        MockedStatic<BazaarActivityStorage> mock = activityStorageMock;
        activityStorageMock = null;
        try {
            FixtureCleanup.closeSafely(mock);
        } finally {
            clear();
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private long retentionCutoffMs() {
        return clock.millis() - retention.toMillis();
    }

    private @NotNull Stream<BazaarActivityRecord> stream(@NotNull ProfileKey key) {
        return all(key).stream();
    }

    private @NotNull Stream<BazaarActivityRecord> within(@NotNull ProfileKey key, long startInclusiveMs) {
        return stream(key).filter(BazaarActivityRecord.recordedSince(startInclusiveMs));
    }

    private @NotNull Stream<BazaarActivityRecord> withinCurrentMarketDay(@NotNull ProfileKey key) {
        return withinCurrentMarketDay(key, clock.instant());
    }

    private @NotNull Stream<BazaarActivityRecord> withinCurrentMarketDay(@NotNull ProfileKey key, @NotNull Instant now) {
        long dayStartMs = TimeUtil.lastBazaarLimitReset(now).toInstant().toEpochMilli();
        return within(key, dayStartMs);
    }

    private @NotNull CommitOutcome commit(@NotNull ProfileKey key, @NotNull BazaarActivityStorage.ActivityOp operation) {
        long cutoffMs = retentionCutoffMs();
        LinkedHashMap<UUID, BazaarActivityRecord> current =
                recordsByProfile.computeIfAbsent(key, ignored -> new LinkedHashMap<>());
        Map<UUID, BazaarActivityRecord> before = new LinkedHashMap<>(current);

        operation.apply(current);
        current.values().removeIf(record -> record.recordedAt() < cutoffMs);

        List<BazaarActivityRecord> removed = new ArrayList<>();
        for (BazaarActivityRecord priorRecord : before.values()) {
            if (!current.containsKey(priorRecord.id())) {
                removed.add(priorRecord);
            }
        }

        boolean changed = !current.equals(before);
        if (changed) {
            version.incrementAndGet();
            generation.bump();
        }

        if (!removed.isEmpty()) {
            new BazaarActivityPrunedEvent(key, removed).post(BazaarUtils.EVENT_BUS);
        }

        return new CommitOutcome(ImmutableMap.copyOf(current), removed.size());
    }

    private record CommitOutcome(@NotNull ImmutableMap<UUID, BazaarActivityRecord> snapshot, int removedCount) {}
}
