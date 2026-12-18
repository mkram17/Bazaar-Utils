package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Post-wire Transactional Outbox facade over the profile-scoped {@link OrderRequestBuffer}.
 *
 * <p>Records immutable, client-initiated {@link OrderRequest} commands the moment a Bazaar
 * action crosses the wire to Hypixel, bridges unordered chat and Orders-screen settlement via
 * reconciled tombstones, and aborts in-flight commands on venue rejection
 * ({@link OrderRejectionEvent}) or profile switch. Pre-submit UI state lives strictly in
 * {@link TransactionAPI} and {@link HandledOrderAPI}, never here.
 */
@Module
public final class OrderRequestAPI extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderRequestAPI.class);

    private static final OrderRequestBuffer BUFFER = new OrderRequestBuffer();

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of(DebugDumpTopic.REQUESTS, 50, OrderRequestAPI::buildDebugDump);

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        OrderRequestBuffer.DebugSnapshot snapshot = BUFFER.captureDebugSnapshot();
        List<OrderRequestBuffer.PendingRequestSnapshot> livePending = snapshot.livePending();
        List<OrderRequestBuffer.ReconciledTombstoneSnapshot> liveTombstones = snapshot.liveTombstones();
        List<OrderRequestBuffer.RequestOutcome> outcomes = snapshot.recentOutcomes();

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root(
                "Bazaar Utils - Request Buffer (last " + OrderRequestBuffer.OUTCOME_HISTORY_CAPACITY + ")");
        root.section("Live Now", live -> live
                .field("pending", livePending.size())
                .field("tombstones", liveTombstones.size()));

        if (!livePending.isEmpty()) {
            root.list("Live Pending", list -> {
                for (var pending : livePending) {
                    list.item("[%s] %s".formatted(pending.request().shortId(), pending.request().describe()), nested -> nested
                            .field("profile", pending.profile().profileName())
                            .field("submitted", "%s (age=%dms, ttlLeft=%dms)".formatted(
                                    TimeUtil.formatLocalTime(pending.submittedAtMs()),
                                    pending.ageMs(),
                                    pending.remainingTtlMs())));
                }
            });
        }
        if (!liveTombstones.isEmpty()) {
            root.list("Live Tombstones", list -> {
                for (var tombstone : liveTombstones) {
                    list.item("[%s] %s".formatted(tombstone.request().shortId(), tombstone.request().describe()), nested -> nested
                            .field("profile", tombstone.profile().profileName())
                            .field("winner", tombstone.winnerSource())
                            .field("reconciled", "%s (age=%dms, ttlLeft=%dms)".formatted(
                                    TimeUtil.formatLocalTime(tombstone.reconciledAtMs()),
                                    tombstone.ageMs(),
                                    tombstone.remainingTtlMs())));
                }
            });
        }

        root.list("Recent Outcomes (newest -> oldest)", list -> {
            if (outcomes.isEmpty()) {
                list.item("none");
                return;
            }

            for (OrderRequestBuffer.RequestOutcome outcome : outcomes) {
                String finishedAt = TimeUtil.formatTimestampWithAge(outcome.finishedAtMs());

                list.item("[%s] [%s] %s".formatted(finishedAt, outcome.request().shortId(), outcome.request().describe()), nested -> {
                    switch (outcome.kind()) {
                        case OrderRequestBuffer.OutcomeKind.Reconciled reconciled -> {
                            nested.field("outcome", "reconciled")
                                    .field("submitted", "%s (latency=%dms)".formatted(
                                            TimeUtil.formatLocalTime(outcome.submittedAtMs()), reconciled.elapsedMs()))
                                    .field("winner", reconciled.winnerSource());
                            if (reconciled.siblingSource() != null && reconciled.siblingDeltaMs() != null) {
                                nested.field("sibling", "%s (+%dms)".formatted(
                                        reconciled.siblingSource(), reconciled.siblingDeltaMs()));
                            }
                        }
                        case OrderRequestBuffer.OutcomeKind.Aborted aborted -> {
                            nested.field("outcome", "aborted")
                                    .field("submitted", "%s (latency=%dms)".formatted(
                                            TimeUtil.formatLocalTime(outcome.submittedAtMs()), aborted.elapsedMs()));
                            if (aborted.reason() != null && !aborted.reason().isBlank()) {
                                nested.field("reason", aborted.reason());
                            }
                        }
                        case OrderRequestBuffer.OutcomeKind.Discarded discarded -> nested
                                .field("outcome", "discarded")
                                .field("submitted", "%s (latency=%dms)".formatted(
                                        TimeUtil.formatLocalTime(outcome.submittedAtMs()), discarded.elapsedMs()));
                        case OrderRequestBuffer.OutcomeKind.Expired expired -> nested
                                .field("outcome", "expired")
                                .field("submitted", "%s (ttl=%dms)".formatted(
                                        TimeUtil.formatLocalTime(outcome.submittedAtMs()), expired.ttlMs()));
                    }
                });
            }
        });

        return root;
    }

    public static boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        if (request instanceof OrderRequest.Targeted<?> targeted
                && Order.findById(UserOrdersStorage.orders(key), targeted.target().id())
                        .filter(Order::isActionable)
                        .isEmpty()) {
            LOG.debug("Dropped stale targeted request (target no longer actionable): {}", request);

            return false;
        }

        if (!BUFFER.submit(key, request)) {
            LOG.debug("Dropped duplicate request (dedup-rejected): {}", request);

            return false;
        }

        LOG.info("[{}] Request submitted: {}", key.profileName(), request);

        return true;
    }

    public static @NotNull List<OrderRequest<?>> pending(@NotNull ProfileKey key) {
        return BUFFER.pending(key);
    }

    public static <R extends OrderRequest<?>> @NotNull OrderRequestBuffer.Lookup<R> resolve(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @NotNull Predicate<R> match,
            @NotNull BazaarDataOrigin.UserPositionEvent caller,
            @NotNull Class<?> callerSource) {
        return BUFFER.resolve(key, type, match, caller, callerSource);
    }

    public static void reconcile(
            @NotNull ProfileKey key,
            @NotNull UUID requestId,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        BUFFER.reconcile(key, requestId, by, source);
    }

    public static void reconcileAll(
            @NotNull ProfileKey key,
            @NotNull Collection<UUID> requestIds,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        BUFFER.reconcileAll(key, requestIds, by, source);
    }

    public static @NotNull Optional<OrderRequest<?>> discard(
            @NotNull ProfileKey key,
            @NotNull UUID requestId) {
        return BUFFER.discard(key, requestId);
    }

    public static @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, reason);

        return reportAbort(aborted, reason, "pending request");
    }

    public static @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, match, reason);

        return reportAbort(aborted, reason, "matching pending request");
    }

    public static <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, type, reason);

        return reportAbort(aborted, reason, "pending " + type.getSimpleName() + " request");
    }

    private static <R extends OrderRequest<?>> Optional<R> reportAbort(
            @NotNull Optional<R> aborted,
            @Nullable String reason,
            @NotNull String missingLabel) {
        if (aborted.isEmpty()) {
            LOG.debug("Abort missed ({}) — no {}", reason, missingLabel);
        } else {
            logAbort(aborted.get(), reason);
        }

        return aborted;
    }

    private static void logAbort(@NotNull OrderRequest<?> request, @Nullable String reason) {
        if (reason != null && !reason.isBlank()) {
            LOG.warn("Aborted request ({}): {}", reason, request);
        } else {
            LOG.debug("Request aborted: {}", request);
        }
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onDailyLimitReached(OrderRejectionEvent.DailyLimitReached event) {
        Predicate<OrderRequest<?>> match = switch (event) {
            case OrderRejectionEvent.DailyLimitReached.BuyCoins _ ->
                    request -> request instanceof OrderRequest.Place place && place.side() == TransactionType.Side.BUY;
            case OrderRejectionEvent.DailyLimitReached.SellItemsValue _ ->
                    request -> (request instanceof OrderRequest.Place place && place.side() == TransactionType.Side.SELL)
                            || request instanceof OrderRequest.Flip;
        };
        ProfileKey.current().ifPresent(key -> abort(key, match, event.message));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onOrderNotFound(OrderRejectionEvent.OrderNotFound event) {
        ProfileKey.current().ifPresent(key -> abort(
                key,
                request -> request instanceof OrderRequest.Targeted<?>,
                event.message));
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        OrderRequestBuffer.ClearCounts cleared = BUFFER.clear();

        if (cleared.pending() > 0 || cleared.tombstones() > 0) {
            LOG.debug("Cleared {} pending request(s) and {} tombstone(s) on profile change", cleared.pending(), cleared.tombstones());
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent ignored) {
        OrderRequestBuffer.ClearCounts cleared = BUFFER.clear();

        if (cleared.pending() > 0 || cleared.tombstones() > 0) {
            LOG.debug("Cleared {} pending request(s) and {} tombstone(s) on server disconnect", cleared.pending(), cleared.tombstones());
        }
    }
}
