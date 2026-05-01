package com.github.mkram17.bazaarutils.data.bazaar.sources.chat;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.market.InstantDealChatEvent;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.List;

@DataSource
public final class InstantDealDataSource extends BUListener {
    @Subscription(priority = Priority.FIRST)
    private void onInstantBuy(@NotNull InstantDealChatEvent.InstantBuy event) {
        if (event.amount <= 0) return;

        applyDeal(event.product, TransactionType.INSTANT_BUY, event.totalCoins, event.amount, event.receivedAt);
    }

    @Subscription(priority = Priority.FIRST)
    private void onInstantSell(@NotNull InstantDealChatEvent.InstantSell event) {
        if (event.amount <= 0) return;

        applyDeal(event.product, TransactionType.INSTANT_SELL, event.totalCoins, event.amount, event.receivedAt);
    }

    private void applyDeal(@NotNull String productDisplayName, @NotNull TransactionType transaction, double totalCoins, int volume, long receivedAt) {
        var origin = new BazaarDataOrigin.InstantDeal(receivedAt);

        var product = ProductInfo.fromDisplayName(productDisplayName).orElse(null);
        if (product == null) {
            Util.logMessage("%s — Instant deal skipped (unknown product): %s".formatted(origin.describe(), productDisplayName));

            return;
        }

        String productId = product.getProductId();

        var mutation = BookMutation.<BazaarDataOrigin.InstantDeal>walk(transaction, volume);
        var outcome = mutation.apply(productId, origin);
        if (outcome.changed()) {
            if (transaction == TransactionType.INSTANT_BUY && Double.isFinite(totalCoins)) {
                double unitPrice = PriceInfo.truncateNum(totalCoins / volume);
                PlayerActionUtil.notifyAll("%s — Book walk: %s %s Δ%d @ %.4f".formatted(
                        origin.describe(), transaction.getPriceType(),
                        productId, volume, unitPrice), NotificationType.BAZAARDATA);
            } else {
                PlayerActionUtil.notifyAll("%s — Book walk: %s %s Δ%d (%.1f coins net)".formatted(
                        origin.describe(), transaction.getPriceType(),
                        productId, volume, totalCoins), NotificationType.BAZAARDATA);
            }
        }

        var settled = FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.SESSION);
        settled.postEvents();

        if (outcome.changed() || !settled.changedProducts().isEmpty()) {
            new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS);
        }
    }
}
