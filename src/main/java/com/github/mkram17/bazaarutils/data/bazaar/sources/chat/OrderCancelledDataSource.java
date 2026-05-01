package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

@DataSource
public final class OrderCancelledDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    public void onBuyOrderCancelled(BazaarChatEvent.BuyOrderCancelled event) {
        var origin = new BazaarDataOrigin.OrderCancelled(event.receivedAt);

        applyCancel(null, TransactionType.BUY_ORDER, new OrderRefund.Coins(event.refundedCoins), origin);
    }

    @Subscription(priority = Priority.FIRST)
    public void onSellOfferCancelled(BazaarChatEvent.SellOfferCancelled event) {
        var origin = new BazaarDataOrigin.OrderCancelled(event.receivedAt);

        var product = ProductInfo.fromDisplayName(event.product).orElse(null);
        if (product == null) {
            Util.logMessage("%s — Cancel skipped (unknown product): %s".formatted(origin.describe(), event.product));
            return;
        }

        applyCancel(product.getProductId(), TransactionType.SELL_OFFER, new OrderRefund.Items(event.amount), origin);
    }

    /**
     * Resolves the cancelled order via {@link OrderResolver#forCancelCandidates} and
     * {@link OrderResolver#selectCancelTarget}, and evicts it.
     *
     * @param productId the resolved product ID, or {@code null} for a buy cancellation, which
     *                  reports only the coins refunded
     * @param refunded  typed refund reported by the message: {@link OrderRefund.Coins} for a buy
     *                  order, {@link OrderRefund.Items} for a sell offer
     */
    private void applyCancel(
            @Nullable String productId,
            @NotNull TransactionType transaction,
            @NotNull OrderRefund refunded,
            @NotNull BazaarDataOrigin.OrderCancelled origin) {
        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var storage = UserOrdersStorage.orders(key);

        var candidates = OrderResolver.forCancelCandidates(productId, transaction, refunded, storage);
        if (candidates.isEmpty()) {
            Util.logMessage("%s — Cancel skipped (no candidate — already screen-reconciled, or untracked): type=%s refunded=%s".formatted(
                    origin.describe(), transaction.getPriceType(), refunded.describe()));
            return;
        }

        var matched = OrderResolver.selectCancelTarget(candidates, refunded);

        if (candidates.size() > 1) {
            Util.logMessage("%s — Cancel ambiguous among %d candidates, choice: %s".formatted(
                    origin.describe(), candidates.size(), matched.describe()));
        }

        Order settled = matched.unclaimedFilled() > 0
                ? matched.withClaim(matched.unclaimedFilled(), origin)
                : matched;
        var cancelled = settled.cancelled(origin);
        BookMutation<BazaarDataOrigin.OrderCancelled> mutation = matched.isOpen()
                ? BookMutation.withdrawn(transaction, matched.pricePerItem(), matched.unfilledAmount())
                : BookMutation.none();
        var delta = new OrderDelta.Evict<>(matched, cancelled, mutation);

        PlayerActionUtil.notifyAll("%s — Cancelled: %s".formatted(origin.describe(), delta.after().describe()), NotificationType.ORDERDATA);

        var storageOp = UserOrdersStorage.StorageOp.replace(delta.before(), ignored -> delta.after())
                .then(UserOrdersStorage.StorageOp.reindexIfOffsets(delta.before(), delta.after()));

        // Only withdraw from the book if the order was still resting on it (not already Expired).
        if (delta.mutation() instanceof BookMutation.None) {
            UserOrdersStorage.apply(key, storageOp);

            delta.events(key).forEach(event -> event.post(BazaarUtils.EVENT_BUS));
            return;
        }

        var outcome = delta.mutation().apply(delta.productId(), origin);
        if (outcome.changed()) {
            PlayerActionUtil.notifyAll("%s — Book decrement: %s %s Δ%d @ %.4f (cancelled)".formatted(
                    origin.describe(),
                    transaction.getPriceType(),
                    matched.productId(), matched.unfilledAmount(), matched.pricePerItem()), NotificationType.BAZAARDATA);
        }

        var result = FillInference.applyAndSettle(key, List.of(outcome), origin, storageOp);

        delta.events(key).forEach(e -> e.post(BazaarUtils.EVENT_BUS));

        if (outcome.changed() || !result.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
