package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityFold;
import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityPrunedEvent;
import com.github.mkram17.bazaarutils.features.gui.overlays.BazaarLimitsVisualizer;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.github.mkram17.bazaarutils.utils.storage.profile.PagedProfileStorage;

import com.google.common.collect.ImmutableMap;
import net.minecraft.client.Minecraft;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Per-profile persistent storage for {@link BazaarActivityRecord}s keyed in insertion order
 * by {@link UUID} for {@code O(1)} lifecycle updates.
 *
 * <p>Read paths are pure and never mutate persisted state or emit {@link BazaarActivityPrunedEvent}:
 * expired records are filtered in memory against {@link #retentionCutoffMs()}. Destructive
 * pruning runs only on writes ({@link #apply}), {@link ProfileChangeEvent}, and explicit
 * maintenance ({@link #pruneByRetention}, {@link #clear}).
 */
@NullMarked
public final class BazaarActivityStorage {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarActivityStorage.class);

    /** Schema version 0; lazy-loaded, resident, quarantine corrupted files. */
    private static final PagedProfileStorage<ImmutableMap<UUID, BazaarActivityRecord>> STORAGE =
            new PagedProfileStorage<>(
                    0,
                    "bazaar_activity",
                    ImmutableMap::of,
                    ignoredVersion -> BazaarActivityRecord.CODEC.listOf()
                            .xmap(BazaarActivityStorage::indexById, map -> List.copyOf(map.values())),
                    StoragePolicy.LAZY_DEFAULT
            );

    @BazaarUtilsModule(phase = InitPhase.MAIN)
    public static final class ProfilePrefetchListener {
        @Subscription
        private void onProfileChange(ProfileChangeEvent ignored) {
            ProfileKey.current().ifPresent(key ->
                    CompletableFuture.runAsync(() -> {
                        STORAGE.get(key.toIdentity());
                        Minecraft.getInstance().execute(() -> {
                            STORAGE.notifyLoaded();
                            pruneByRetention(key);
                        });
                    }, BazaarUtilsWorkerExecutor.io()));
        }
    }

    private BazaarActivityStorage() {}

    // ── Read API ──────────────────────────────────────────────────────────────

    /** Pull-only generation advancing whenever any profile's activity records change or finish loading. */
    public static Generation generation() {
        return STORAGE.generation();
    }

    public static long retentionCutoffMs() {
        return System.currentTimeMillis() - BazaarUtilsConfig.activityRetentionMs();
    }

    /** Returns all non-expired records for {@code key} without triggering writes or prune events. */
    public static List<BazaarActivityRecord> all(ProfileKey key) {
        long cutoffMs = retentionCutoffMs();

        return filterNonExpired(STORAGE.get(key.toIdentity()), cutoffMs);
    }

    /**
     * Non-blocking counterpart to {@link #all(ProfileKey)} for UI/Render-thread readers:
     * returns cached/staged non-expired records immediately, or empty while triggering a
     * single-flight background prefetch on {@link BazaarUtilsWorkerExecutor#io()}.
     */
    public static List<BazaarActivityRecord> peekAll(ProfileKey key) {
        return STORAGE.peekOrPrefetch(key.toIdentity())
                .map(loaded -> filterNonExpired(loaded, retentionCutoffMs()))
                .orElse(List.of());
    }

    /** Non-blocking stream of current market day records backed by {@link #peekAll(ProfileKey)}. */
    public static Stream<BazaarActivityRecord> peekWithinCurrentMarketDay(ProfileKey key) {
        return peekWithinCurrentMarketDay(key, Instant.now());
    }

    /** Non-blocking stream of current market day records anchored to {@code now}. */
    public static Stream<BazaarActivityRecord> peekWithinCurrentMarketDay(ProfileKey key, Instant now) {
        long dayStartMs = TimeUtil.lastBazaarLimitReset(now).toInstant().toEpochMilli();
        return peekAll(key).stream().filter(BazaarActivityRecord.recordedSince(dayStartMs));
    }

    public static Optional<BazaarActivityRecord> find(ProfileKey key, UUID id) {
        long cutoffMs = retentionCutoffMs();
        BazaarActivityRecord record = STORAGE.get(key.toIdentity()).get(id);
        if (record == null || record.recordedAt() < cutoffMs) return Optional.empty();

        return Optional.of(record);
    }

    public static Stream<BazaarActivityRecord> stream(ProfileKey key) {
        return all(key).stream();
    }

    public static Stream<BazaarActivityRecord> within(ProfileKey key, long startInclusiveMs) {
        return stream(key).filter(BazaarActivityRecord.recordedSince(startInclusiveMs));
    }

    public static Stream<BazaarActivityRecord> withinCurrentMarketDay(ProfileKey key) {
        long dayStartMs = TimeUtil.lastBazaarLimitReset().toInstant().toEpochMilli();
        return within(key, dayStartMs);
    }

    public static <R> R fold(ProfileKey key, BazaarActivityFold<R> fold) {
        return fold.apply(stream(key));
    }

    public static <R> R foldToday(ProfileKey key, BazaarActivityFold<R> fold) {
        return fold.apply(withinCurrentMarketDay(key));
    }

    public static Set<ProfileKey> knownProfiles() {
        return STORAGE.knownKeys().stream()
                .map(ProfileKey::of)
                .collect(Collectors.toUnmodifiableSet());
    }

    // ── Write API ─────────────────────────────────────────────────────────────

    /**
     * Atomically applies {@code operation}, enforces the active retention cutoff, emits
     * {@link BazaarActivityPrunedEvent} for any removed persisted records, and returns the
     * immutable post-commit map keyed by record ID.
     */
    public static ImmutableMap<UUID, BazaarActivityRecord> apply(
            ProfileKey key,
            ActivityOp operation
    ) {
        return commit(key, operation).snapshot();
    }

    public static int clear(ProfileKey key) {
        return commit(key, ActivityOp.clear()).removedCount();
    }

    public static int pruneByRetention(ProfileKey key) {
        return commit(key, ActivityOp.noop()).removedCount();
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final DebugDumpTopic TOPIC =
            DebugDumpTopic.of("data/activity", "Bazaar Activity");

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        Optional<ProfileKey> currentProfile = ProfileKey.current();
        dump.field("Active Profile", currentProfile.map(ProfileKey::profileName).orElse("<none>"))
                .field("Retention", BazaarUtilsConfig.ACTIVITY_RETENTION_DAYS + " day(s)")
                .field("Known Profiles", knownProfiles().size());

        if (currentProfile.isEmpty()) {
            dump.field("Records", "no active profile");
            return;
        }

        ProfileKey profileKey = currentProfile.get();
        long dayStartMs = TimeUtil.lastBazaarLimitReset().toInstant().toEpochMilli();
        List<BazaarActivityRecord> records = all(profileKey);
        DumpSummary summary = dumpSummaryFold(dayStartMs).apply(records);

        String breakdown = summary.countsByKind().isEmpty()
                ? "none"
                : summary.countsByKind().entrySet().stream()
                        .map(entry -> entry.getKey().key() + "=" + entry.getValue())
                        .collect(Collectors.joining(", "));

        dump.field("Total Records", summary.totalCount())
                .field("By Kind", breakdown)
                .field("Today Records", summary.today().count())
                .field("Today Limit Used", Describable.formatPrice(summary.today().limitCoins()))
                .field("Oldest", summary.range().isEmpty()
                        ? "none"
                        : TimeUtil.formatTimestampWithAge(summary.range().oldestMs()))
                .field("Newest", summary.range().isEmpty()
                        ? "none"
                        : TimeUtil.formatTimestampWithAge(summary.range().newestMs()));
    });

    // ── Composable operations ─────────────────────────────────────────────────

    /**
     * Composable mutation over a profile's insertion-ordered activity map. Chain with
     * {@link #then} and commit atomically through {@link BazaarActivityStorage#apply}.
     */
    @FunctionalInterface
    public interface ActivityOp {
        void apply(Map<UUID, BazaarActivityRecord> records);

        default ActivityOp then(ActivityOp next) {
            return records -> {
                apply(records);
                next.apply(records);
            };
        }

        static ActivityOp noop() {
            return records -> {};
        }

        static ActivityOp append(BazaarActivityRecord record) {
            return records -> records.put(record.id(), record);
        }

        static ActivityOp upsertOrder(Order order) {
            return records -> {
                BazaarActivityRecord existing = records.get(order.id());
                if (existing == null) {
                    records.put(order.id(), BazaarActivityRecord.OrderActivity.fromOrder(order));
                } else if (existing instanceof BazaarActivityRecord.OrderActivity orderActivity) {
                    records.put(order.id(), orderActivity.withOrderUpdate(order));
                }
            };
        }

        static ActivityOp recordFlip(Order claimedBuy, Order flippedSell) {
            ActivityOp updateBuy = records -> {
                BazaarActivityRecord existing = records.get(claimedBuy.id());
                if (existing == null) {
                    records.put(claimedBuy.id(), BazaarActivityRecord.BuyOrderActivity.fromOrder(claimedBuy));
                } else if (existing instanceof BazaarActivityRecord.BuyOrderActivity buyActivity) {
                    records.put(claimedBuy.id(), buyActivity.withFlipClaim(claimedBuy));
                }
            };

            return updateBuy.then(append(BazaarActivityRecord.FlipSellActivity.fromFlip(claimedBuy, flippedSell)));
        }

        static ActivityOp clear() {
            return Map::clear;
        }
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    private static CommitOutcome commit(ProfileKey key, ActivityOp operation) {
        long cutoffMs = retentionCutoffMs();
        List<BazaarActivityRecord> removed = new ArrayList<>();
        AtomicReference<ImmutableMap<UUID, BazaarActivityRecord>> committed = new AtomicReference<>(ImmutableMap.of());

        STORAGE.replaceIfChanged(key.toIdentity(), current -> {
            removed.clear();

            LinkedHashMap<UUID, BazaarActivityRecord> working = new LinkedHashMap<>(current);
            operation.apply(working);

            working.values().removeIf(record -> record.recordedAt() < cutoffMs);

            for (BazaarActivityRecord priorRecord : current.values()) {
                if (!working.containsKey(priorRecord.id())) {
                    removed.add(priorRecord);
                }
            }

            ImmutableMap<UUID, BazaarActivityRecord> next = ImmutableMap.copyOf(working);
            committed.set(next);

            return next;
        });

        if (!removed.isEmpty()) {
            LOG.info("[{}] Pruned {} activity record(s)", key.profileName(), removed.size());

            new BazaarActivityPrunedEvent(key, removed).post(BazaarUtils.EVENT_BUS);
        }

        return new CommitOutcome(committed.get(), removed.size());
    }

    private static List<BazaarActivityRecord> filterNonExpired(
            ImmutableMap<UUID, BazaarActivityRecord> records,
            long cutoffMs
    ) {
        if (records.isEmpty()) return List.of();

        List<BazaarActivityRecord> active = new ArrayList<>(records.size());
        for (BazaarActivityRecord record : records.values()) {
            if (record.recordedAt() >= cutoffMs) {
                active.add(record);
            }
        }

        return List.copyOf(active);
    }

    private static ImmutableMap<UUID, BazaarActivityRecord> indexById(
            List<BazaarActivityRecord> records
    ) {
        ImmutableMap.Builder<UUID, BazaarActivityRecord> builder = ImmutableMap.builderWithExpectedSize(records.size());
        for (BazaarActivityRecord record : records) {
            builder.put(record.id(), record);
        }

        return builder.buildKeepingLast();
    }

    private static BazaarActivityFold<DumpSummary> dumpSummaryFold(long dayStartMs) {
        BazaarActivityFold<Map<BazaarActivityRecord.Kind, Long>> countsByKind = BazaarActivityFold.groupingBy(
                BazaarActivityRecord::kind,
                () -> new EnumMap<>(BazaarActivityRecord.Kind.class),
                BazaarActivityFold.counting()
        );

        BazaarActivityFold<TodaySummary> today = BazaarActivityFold.filtering(
                BazaarActivityRecord.recordedSince(dayStartMs),
                BazaarActivityFold.teeing(
                        BazaarActivityFold.counting(),
                        BazaarLimitsVisualizer.DAILY_LIMIT_FOLD,
                        TodaySummary::new
                )
        );

        BazaarActivityFold<TimestampRange> range = BazaarActivityFold.reducing(
                TimestampRange.EMPTY,
                record -> TimestampRange.of(record.recordedAt()),
                TimestampRange::merge
        );

        BazaarActivityFold<Long> totalCount = BazaarActivityFold.counting();

        return BazaarActivityFold.teeing(
                BazaarActivityFold.teeing(totalCount, countsByKind, CountSummary::new),
                BazaarActivityFold.teeing(today, range, WindowSummary::new),
                (counts, window) -> new DumpSummary(counts.total(), counts.byKind(), window.today(), window.range())
        );
    }

    private record CommitOutcome(ImmutableMap<UUID, BazaarActivityRecord> snapshot, int removedCount) {}

    private record CountSummary(long total, Map<BazaarActivityRecord.Kind, Long> byKind) {}

    private record TodaySummary(long count, double limitCoins) {}

    private record WindowSummary(TodaySummary today, TimestampRange range) {}

    private record DumpSummary(
            long totalCount,
            Map<BazaarActivityRecord.Kind, Long> countsByKind,
            TodaySummary today,
            TimestampRange range
    ) {}

    private record TimestampRange(long oldestMs, long newestMs) {
        static final TimestampRange EMPTY = new TimestampRange(Long.MAX_VALUE, Long.MIN_VALUE);

        static TimestampRange of(long timestampMs) {
            return new TimestampRange(timestampMs, timestampMs);
        }

        boolean isEmpty() {
            return oldestMs == Long.MAX_VALUE;
        }

        TimestampRange merge(TimestampRange other) {
            if (isEmpty()) return other;
            if (other.isEmpty()) return this;

            return new TimestampRange(Math.min(oldestMs, other.oldestMs), Math.max(newestMs, other.newestMs));
        }
    }
}
