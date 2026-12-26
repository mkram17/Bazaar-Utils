package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequestBuffer;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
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
    private static final OrderRequestBuffer BUFFER = new OrderRequestBuffer();

    public static boolean submit(@NotNull ProfileKey key, @NotNull OrderRequest<?> request) {
        if (request instanceof OrderRequest.Targeted<?> targeted
                && Order.findById(UserOrdersStorage.orders(key), targeted.target().id())
                        .filter(Order::isActionable)
                        .isEmpty()) {
            Util.logMessage("OrderRequestAPI: dropped stale targeted request (target no longer actionable): " + request.describe());

            return false;
        }

        if (!BUFFER.submit(key, request)) {
            Util.logMessage("OrderRequestAPI: dropped duplicate request (dedup-rejected): " + request.describe());

            return false;
        }

        PlayerActionUtil.notifyAll("Request submitted: " + request.describe(), NotificationType.ORDERDATA);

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

    public static void recordReconciledAll(
            @NotNull ProfileKey key,
            @NotNull Collection<? extends OrderRequest<?>> requests,
            @NotNull BazaarDataOrigin.UserPositionEvent by,
            @NotNull Class<?> source) {
        BUFFER.recordReconciledAll(key, requests, by, source);
    }

    public static @NotNull Optional<OrderRequest<?>> discard(
            @NotNull ProfileKey key,
            @NotNull UUID requestId) {
        return BUFFER.discard(key, requestId);
    }

    public static @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key);

        return reportAbort(aborted, reason, "pending request");
    }

    public static @NotNull Optional<OrderRequest<?>> abort(
            @NotNull ProfileKey key,
            @NotNull Predicate<OrderRequest<?>> match,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, match);

        return reportAbort(aborted, reason, "matching pending request");
    }

    public static <R extends OrderRequest<?>> @NotNull Optional<R> abort(
            @NotNull ProfileKey key,
            @NotNull Class<R> type,
            @Nullable String reason) {
        var aborted = BUFFER.abort(key, type);

        return reportAbort(aborted, reason, "pending " + type.getSimpleName() + " request");
    }

    private static <R extends OrderRequest<?>> @NotNull Optional<R> reportAbort(
            @NotNull Optional<R> aborted,
            @Nullable String reason,
            @NotNull String missingLabel) {
        if (aborted.isEmpty()) {
            Util.logMessage("OrderRequestAPI: abort missed (%s) — no %s".formatted(reason, missingLabel));
        } else {
            if (reason != null && !reason.isBlank()) {
                Util.logMessage("Aborted request (%s): %s".formatted(reason, aborted.get().describe()));
            }
            PlayerActionUtil.notifyAll("Request aborted: " + aborted.get().describe(), NotificationType.ORDERDATA);
        }

        return aborted;
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onDailyLimitReached(@NotNull OrderRejectionEvent.DailyLimitReached event) {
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
    private void onOrderNotFound(@NotNull OrderRejectionEvent.OrderNotFound event) {
        ProfileKey.current().ifPresent(key -> abort(
                key,
                request -> request instanceof OrderRequest.Targeted<?>,
                event.message));
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        BUFFER.clear();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        BUFFER.clear();
    }
}
