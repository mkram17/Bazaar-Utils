package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.*;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;
import java.util.UUID;

@DataSource
public final class OrderClaimedDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderClaimedDataSource.class);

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
            BazaarConversions.reportUnresolvedProduct(LOG, productDisplayName);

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
                LOG.debug("Claim already reconciled earlier by {}: {} {} {}x",
                        source.getSimpleName(), productId, transaction.getSide(), volume);

                yield null;
            }
            case OrderRequestBuffer.Lookup.Pending(var claimRequest) -> {
                var exact = claimRequest.resolveTarget(storage).orElse(null);

                if (exact != null) {
                    LOG.debug("Claim resolved via request [{}]: {}", claimRequest, exact);

                    yield new ResolvedClaim(exact, claimRequest.id(), "request");
                }

                var fallback = selectFallback(productId, transaction, price, volume, storage);
                if (fallback == null) {
                    OrderRequestAPI.discard(key, claimRequest.id());
                    LOG.warn("Claim skipped (pending request target missing & no fallback): request={}", claimRequest);

                    yield null;
                }

                LOG.warn("Claim request target stale [{}], resolved via fallback: {}", claimRequest, fallback);

                yield new ResolvedClaim(fallback, claimRequest.id(), "stale-request-fallback");
            }
            case OrderRequestBuffer.Lookup.None() -> {
                var fallback = selectFallback(productId, transaction, price, volume, storage);

                if (fallback == null) {
                    LOG.debug("Claim skipped (no request & no candidate — already screen-reconciled or untracked): product={} type={} price={} volume={}",
                            productId, transaction.getPriceType(),
                            Describable.price(pricePerUnit), volume);

                    yield null;
                }

                LOG.debug("Claim resolved via fallback (no request): {}", fallback);

                yield new ResolvedClaim(fallback, null, "fallback");
            }
        };
        if (resolution == null) return;

        var matched = resolution.target();
        var requestId = resolution.requestId();

        var delta = OrderRequest.Claim.compose(matched, volume, origin, storage);
        int fillGap = delta.after().filledAmount() - matched.filledAmount();

        if (fillGap > 0) {
            LOG.debug("Claim Δ+{} (unclaimed={}, inferred fillGap=+{}): {}",
                    volume, matched.unclaimedFilled(), fillGap, matched);
        } else {
            LOG.debug("Claim Δ+{} (unclaimed={}): {}",
                    volume, matched.unclaimedFilled(), matched);
        }
        OrderResolutionAudit.record(
                key,
                OrderClaimedDataSource.class,
                "Claimed +%dx".formatted(volume),
                resolution.path(),
                delta.after());

        var storageOp = UserOrdersStorage.StorageOp.replace(delta.before(), ignored -> delta.after())
                .then(UserOrdersStorage.StorageOp.reindexIfOffsets(delta.before(), delta.after()));

        List<Order> committed;
        boolean bookChanged = false;

        if (delta.mutation() instanceof BookMutation.None) {
            committed = UserOrdersStorage.apply(key, storageOp);
        } else {
            var outcome = delta.mutation().apply(delta.productId(), origin);
            var result = FillInference.applyAndSettle(key, List.of(outcome), origin, storageOp);
            committed = result.ordersOrElse(key, List.of());
            bookChanged = outcome.changed() || !result.changedProducts().isEmpty();
        }

        if (delta.after().isTerminal()) {
            RenderedOrdersAPI.projectRemoval(key, delta.before().id());
        }

        if (requestId != null) {
            OrderRequestAPI.reconcile(key, requestId, origin, OrderClaimedDataSource.class);
        }

        var resolved = Order.findById(committed, delta.before().id()).orElse(delta.after());
        delta.events(resolved, key).forEach(event -> event.post(BazaarUtils.EVENT_BUS));

        if (bookChanged) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }

    private static @Nullable Order selectFallback(
            String productId,
            TransactionType transaction,
            PriceInfo price,
            int volume,
            List<Order> storage) {
        var candidates = OrderResolver.forClaimCandidates(productId, transaction, price, volume, storage);
        if (candidates.isEmpty()) return null;

        var matched = OrderResolver.selectClaimTarget(candidates, price, volume);
        if (candidates.size() > 1) {
            LOG.warn("Claim ambiguous among {} candidates, choice: {}", candidates.size(), matched);
        }

        return matched;
    }

    private record ResolvedClaim(Order target, @Nullable UUID requestId, String path) {}
}