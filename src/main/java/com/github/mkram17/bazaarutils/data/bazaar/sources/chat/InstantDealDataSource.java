package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderDelta;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

@DataSource
public final class InstantDealDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(InstantDealDataSource.class);

    @Subscription(priority = Priority.FIRST)
    public void onInstantBuy(BazaarChatEvent.InstantBuy event) {
        var pricePerUnit = PriceInfo.truncateNum(event.totalCoins / event.amount);

        applyDeal(event.product, TransactionType.INSTANT_BUY, pricePerUnit, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    public void onInstantSell(BazaarChatEvent.InstantSell event) {
        var pricePerUnit = PriceInfo.truncateNum(event.totalCoins / event.amount);

        applyDeal(event.product, TransactionType.INSTANT_SELL, pricePerUnit, event.amount, event.receivedAt);
    }

    private void applyDeal(@NotNull String productDisplayName, @NotNull TransactionType transaction, double pricePerUnit, int volume, long receivedAt) {
        var origin = new BazaarDataOrigin.InstantDeal(receivedAt);

        var product = ProductInfo.fromDisplayName(productDisplayName).orElse(null);
        if (product == null) {
            BazaarConversions.reportUnresolvedProduct(LOG, productDisplayName);

            return;
        }

        String productId = product.getProductId();

        var mutation = BookMutation.<BazaarDataOrigin.InstantDeal>walk(transaction, volume);
        var delta = new OrderDelta.BookOnly<>(productId, mutation);

        var outcome = delta.mutation().apply(delta.productId(), origin);
        if (outcome.changed()) {
            LOG.debug("Book walk: {} {} Δ{} @ {}", transaction.getPriceType(), productId, volume, (Describable) () -> Describable.formatPrice(pricePerUnit));
        }

        var settled = FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.ALWAYS);

        if (outcome.changed() || !settled.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(delta.productId(), origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
