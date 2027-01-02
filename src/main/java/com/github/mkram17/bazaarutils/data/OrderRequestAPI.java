package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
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
@NullMarked
@BazaarUtilsModule(priority = Priority.HIGH)
public final class OrderRequestAPI {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderRequestAPI.class);

    private static final OrderRequestBuffer BUFFER = new OrderRequestBuffer();

    // ── Public API ────────────────────────────────────────────────────────────

    public static boolean submit(ProfileKey key, OrderRequest<?> request) {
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

    public static List<OrderRequest<?>> pending(ProfileKey key) {
        return BUFFER.pending(key);
    }

    public static <R extends OrderRequest<?>> OrderRequestBuffer.Lookup<R> resolve(
            ProfileKey key,
            Class<R> type,
            Predicate<R> match,
            BazaarDataOrigin.UserPositionEvent caller,
            Class<?> callerSource
    ) {
        return BUFFER.resolve(key, type, match, caller, callerSource);
    }

    public static void reconcile(
            ProfileKey key,
            UUID requestId,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        BUFFER.reconcile(key, requestId, by, source);
    }

    public static void reconcileAll(
            ProfileKey key,
            Collection<UUID> requestIds,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        BUFFER.reconcileAll(key, requestIds, by, source);
    }

    public static void recordReconciledAll(
            ProfileKey key,
            Collection<? extends OrderRequest<?>> requests,
            BazaarDataOrigin.UserPositionEvent by,
            Class<?> source
    ) {
        BUFFER.recordReconciledAll(key, requests, by, source);
    }

    public static Optional<OrderRequest<?>> discard(
            ProfileKey key,
            UUID requestId
    ) {
        return BUFFER.discard(key, requestId);
    }

    public static Optional<OrderRequest<?>> abort(
            ProfileKey key,
            @Nullable String reason
    ) {
        var aborted = BUFFER.abort(key, reason);
        return reportAbort(aborted, reason, "pending request");
    }

    public static Optional<OrderRequest<?>> abort(
            ProfileKey key,
            Predicate<OrderRequest<?>> match,
            @Nullable String reason
    ) {
        var aborted = BUFFER.abort(key, match, reason);
        return reportAbort(aborted, reason, "matching pending request");
    }

    public static <R extends OrderRequest<?>> Optional<R> abort(
            ProfileKey key,
            Class<R> type,
            @Nullable String reason
    ) {
        var aborted = BUFFER.abort(key, type, reason);
        return reportAbort(aborted, reason, "pending " + type.getSimpleName() + " request");
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(ProfileChangeEvent ignored) {
        OrderRequestBuffer.ClearCounts cleared = BUFFER.clear();

        if (cleared.pending() > 0 || cleared.tombstones() > 0) {
            LOG.debug("Cleared {} pending request(s) and {} tombstone(s) on profile change",
                    cleared.pending(), cleared.tombstones());
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent ignored) {
        OrderRequestBuffer.ClearCounts cleared = BUFFER.clear();

        if (cleared.pending() > 0 || cleared.tombstones() > 0) {
            LOG.debug("Cleared {} pending request(s) and {} tombstone(s) on server disconnect",
                    cleared.pending(), cleared.tombstones());
        }
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onDailyLimitReached(OrderRejectionEvent.DailyLimitReached event) {
        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return;

        Predicate<OrderRequest<?>> match = switch (event) {
            case OrderRejectionEvent.DailyLimitReached.BuyCoins _ ->
                    request -> request instanceof OrderRequest.Place place && place.side() == TransactionType.Side.BUY;
            case OrderRejectionEvent.DailyLimitReached.SellItemsValue _ ->
                    request -> (request instanceof OrderRequest.Place place && place.side() == TransactionType.Side.SELL)
                            || request instanceof OrderRequest.Flip;
        };

        abort(key, match, event.message);
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onOrderNotFound(OrderRejectionEvent.OrderNotFound event) {
        ProfileKey.current().ifPresent(key ->
                abort(key, request -> request instanceof OrderRequest.Targeted<?>, event.message));
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final DebugDumpTopic TOPIC =
            DebugDumpTopic.of("orders/requests", "Request Buffer");

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry
            .live(TOPIC, BUFFER)
            .withSubtitle("(last " + OrderRequestBuffer.OUTCOME_HISTORY_CAPACITY + ")");

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static <R extends OrderRequest<?>> Optional<R> reportAbort(
            Optional<R> aborted,
            @Nullable String reason,
            String missingLabel
    ) {
        if (aborted.isEmpty()) {
            LOG.debug("Abort missed ({}) — no {}", reason, missingLabel);
        } else {
            logAbort(aborted.get(), reason);
        }

        return aborted;
    }

    private static void logAbort(OrderRequest<?> request, @Nullable String reason) {
        if (reason != null && !reason.isBlank()) {
            LOG.warn("Aborted request ({}): {}", reason, request);
        } else {
            LOG.debug("Request aborted: {}", request);
        }
    }
}
