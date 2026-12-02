package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

@DataSource
public final class OrderClaimedDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    private void onBuyOrderClaimed(@NotNull OrderChatEvent.BuyOrderClaimed event) {
        applyClaim(event.product, TransactionType.BUY_ORDER, event.pricePerUnit, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    private void onSellOfferClaimed(@NotNull OrderChatEvent.SellOfferClaimed event) {
        applyClaim(event.product, TransactionType.SELL_OFFER, event.pricePerUnit, event.amount, event.receivedAt);
    }

    private void applyClaim(@NotNull String productDisplayName, @NotNull TransactionType transaction, double pricePerUnit, int volume, long receivedAt) {
        var origin = new BazaarDataOrigin.OrderClaimed(receivedAt);

        var key = ProfileKey.requireProfile(origin.describe());
        if (key == null) return;

        var product = ProductInfo.fromDisplayName(productDisplayName).orElse(null);
        if (product == null) {
            Util.logMessage("%s — Claim skipped (unknown product): %s".formatted(origin.describe(), productDisplayName));

            return;
        }

        String productId = product.getProductId();
        var storage = UserOrdersStorage.orders(key);
        var price = PriceInfo.displayed(pricePerUnit);

        var resolution = OrderResolver.resolveTarget(
                key,
                storage,
                OrderRequest.Claim.class,
                request -> request.matches(productId, transaction, price, volume),
                () -> OrderMatcher.matchClaim(storage, productId, transaction, price, volume),
                origin,
                OrderClaimedDataSource.class);

        var matchedResolution = switch (resolution) {
            case OrderResolver.Resolution.AlreadyReconciled(var bySource) -> {
                Util.logMessage("%s — Claim already reconciled by %s: %s %s %dx"
                        .formatted(origin.describe(), bySource.getSimpleName(), productId, transaction.getSide(), volume));

                yield null;
            }
            case OrderResolver.Resolution.Skipped(var reason, var discarded) -> {
                switch (reason) {
                    case STALE_REQUEST_NO_FALLBACK ->
                            Util.logMessage("%s — Claim skipped (pending request target missing & no fallback): request=%s"
                                    .formatted(origin.describe(), discarded != null ? discarded.describe() : "none"));
                    case NO_CANDIDATE ->
                            Util.logMessage("%s — Claim skipped (no request & no candidate — already screen-reconciled or untracked): product=%s type=%s price=%.4f volume=%d"
                                    .formatted(origin.describe(), productId, transaction.getPriceType(), pricePerUnit, volume));
                }

                yield null;
            }
            case OrderResolver.Resolution.Resolved<Order> r -> {
                if (r.isAmbiguous()) {
                    Util.logMessage("%s — Claim ambiguous among %d candidates, choice: %s".formatted(
                            origin.describe(), r.candidateCount(), r.value().describe()));
                }

                switch (r.path()) {
                    case REQUEST -> Util.logMessage("%s — Claim resolved via request [%s]: %s"
                            .formatted(origin.describe(), r.request().describe(), r.value().describe()));
                    case STALE_REQUEST_FALLBACK -> Util.logMessage("%s — Claim request target stale [%s], resolved via fallback: %s"
                            .formatted(origin.describe(), r.request().describe(), r.value().describe()));
                    case FALLBACK -> Util.logMessage("%s — Claim resolved via fallback (no request): %s"
                            .formatted(origin.describe(), r.value().describe()));
                }

                yield r;
            }
        };
        if (matchedResolution == null) return;

        var matched = matchedResolution.value();
        var requestId = matchedResolution.requestId();

        var delta = OrderRequest.Claim.compose(matched, volume, origin);
        int fillGap = delta.after().filledAmount() - matched.filledAmount();

        PlayerChat.notifyAll("%s — Claim Δ+%d (unclaimed=%d%s): %s".formatted(
                origin.describe(), volume, matched.unclaimedFilled(),
                fillGap > 0 ? ", inferred fillGap=+" + fillGap : "",
                matched.describe()), NotificationType.ORDERDATA);

        var result = OrderSettlement.commit(key, delta, origin);
        List<Order> committed = result.primaryOrders();

        if (delta.after().isTerminal()) {
            RenderedOrdersAPI.projectRemoval(key, delta.before().id());
        }

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderClaimedDataSource.class);
        }

        var resolved = Order.findById(committed, delta.before().id()).orElse(delta.after());
        delta.events(resolved, key).forEach(e -> e.post(BazaarUtils.EVENT_BUS));
        result.postInferredEvents();

        if (result.anyChanged()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
