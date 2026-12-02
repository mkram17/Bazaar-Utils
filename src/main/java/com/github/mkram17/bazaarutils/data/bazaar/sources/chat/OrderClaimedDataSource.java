package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;
import java.util.UUID;

@DataSource
public final class OrderClaimedDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    public void onBuyOrderClaimed(BazaarChatEvent.BuyOrderClaimed event) {
        applyClaim(event.product, TransactionType.BUY_ORDER, event.pricePerUnit, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    public void onSellOfferClaimed(BazaarChatEvent.SellOfferClaimed event) {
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

        var lookup = OrderRequestAPI.resolve(
                key,
                OrderRequest.Claim.class,
                request -> OrderResolver.matches(request, productId, transaction, price, volume),
                origin,
                OrderClaimedDataSource.class);

        ResolvedClaim resolution = switch (lookup) {
            case OrderRequestBuffer.Lookup.Reconciled(var ignored, var by, var source) -> {
                Util.logMessage("%s — Claim already reconciled by %s: %s %s %dx"
                        .formatted(origin.describe(), source.getSimpleName(), productId, transaction.getSide(), volume));

                yield null;
            }
            case OrderRequestBuffer.Lookup.Pending(var claimRequest) -> {
                var exact = Order.findById(storage, claimRequest.target().id())
                        .filter(Order::isActionable)
                        .orElse(null);

                if (exact != null) {
                    Util.logMessage("%s — Claim resolved via request [%s]: %s"
                            .formatted(origin.describe(), claimRequest.describe(), exact.describe()));

                    yield new ResolvedClaim(exact, claimRequest.id());
                }

                var fallback = selectFallback(productId, transaction, price, volume, storage, origin);
                if (fallback == null) {
                    OrderRequestAPI.discard(key, claimRequest.id());
                    Util.logMessage("%s — Claim skipped (pending request target missing & no fallback): request=%s"
                            .formatted(origin.describe(), claimRequest.describe()));

                    yield null;
                }

                Util.logMessage("%s — Claim request target stale [%s], resolved via fallback: %s"
                        .formatted(origin.describe(), claimRequest.describe(), fallback.describe()));

                yield new ResolvedClaim(fallback, claimRequest.id());
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var fallback = selectFallback(productId, transaction, price, volume, storage, origin);

                if (fallback == null) {
                    Util.logMessage("%s — Claim skipped (no request & no candidate — already screen-reconciled or untracked): product=%s type=%s price=%.4f volume=%d"
                            .formatted(origin.describe(), productId, transaction.getPriceType(), pricePerUnit, volume));

                    yield null;
                }

                Util.logMessage("%s — Claim resolved via fallback (no request): %s"
                        .formatted(origin.describe(), fallback.describe()));

                yield new ResolvedClaim(fallback, null);
            }
        };
        if (resolution == null) return;

        var matched = resolution.target();
        var requestId = resolution.requestId();

        var delta = OrderRequest.Claim.compose(matched, volume, origin);
        int fillGap = delta.after().filledAmount() - matched.filledAmount();

        PlayerChat.info("%s — Claim Δ+%d (unclaimed=%d%s): %s".formatted(
                origin.describe(), volume, matched.unclaimedFilled(),
                fillGap > 0 ? ", inferred fillGap=+" + fillGap : "",
                matched.describe()), NotificationType.ORDERDATA);

        var storageOp = UserOrdersStorage.StorageOp.replace(delta.before(), ignored -> delta.after())
                .then(UserOrdersStorage.StorageOp.reindexIfOffsets(delta.before(), delta.after()));

        if (delta.mutation() instanceof BookMutation.None) {
            // Pure claim transition (or non-open order) — no book change, so skip FillInference and BazaarDataUpdateEvent.
            var committed = UserOrdersStorage.apply(key, storageOp);

            if (requestId != null) {
                OrderRequestAPI.reconcile(key, requestId, origin, OrderClaimedDataSource.class);
            }

            var resolved = Order.findById(committed, delta.before().id()).orElse(delta.after());
            delta.events(resolved, key).forEach(e -> e.post(BazaarUtils.EVENT_BUS));

            return;
        }

        var outcome = delta.mutation().apply(delta.productId(), origin);
        var result = FillInference.applyAndSettle(key, List.of(outcome), origin, storageOp);

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderClaimedDataSource.class);
        }

        var resolved = Order.findById(result.ordersOrElse(key, List.of()), delta.before().id())
                .orElse(delta.after());
        delta.events(resolved, key).forEach(e -> e.post(BazaarUtils.EVENT_BUS));

        if (outcome.changed() || !result.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }

    private static @Nullable Order selectFallback(
            String productId,
            TransactionType transaction,
            PriceInfo price,
            int volume,
            List<Order> storage,
            BazaarDataOrigin.OrderClaimed origin) {
        var candidates = OrderResolver.forClaimCandidates(productId, transaction, price, volume, storage);
        if (candidates.isEmpty()) return null;

        var matched = OrderResolver.selectClaimTarget(candidates, price, volume);
        if (candidates.size() > 1) {
            Util.logMessage("%s — Claim ambiguous among %d candidates, choice: %s".formatted(
                    origin.describe(), candidates.size(), matched.describe()));
        }

        return matched;
    }

    private record ResolvedClaim(Order target, @Nullable UUID requestId) {}
}