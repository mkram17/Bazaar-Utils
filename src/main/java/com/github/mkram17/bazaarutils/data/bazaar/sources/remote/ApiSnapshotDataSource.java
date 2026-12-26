package com.github.mkram17.bazaarutils.data.bazaar.sources.remote;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcher;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataBatchUpdateEvent;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import org.jetbrains.annotations.NotNull;

import java.util.*;

@DataSource
public final class ApiSnapshotDataSource extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ApiSnapshotDataSource.class);

    public ApiSnapshotDataSource() {}

    @Subscription(priority = Priority.FIRST)
    private void onApiSnapshot(@NotNull ApiSnapshotEvent event) {
        var origin = event.getOrigin();

        var trackedProducts = openOrderProducts();
        var outcomes = trackedProducts.isEmpty()
                ? List.<BookMutation.MutationOutcome>of()
                : new ArrayList<BookMutation.MutationOutcome>(trackedProducts.size());
        var changed = new HashSet<String>();

        for (var entry : event.getSnapshot().entrySet()) {
            String productId = entry.getKey();
            var product = entry.getValue();

            var askOutcome = BookMutation.splice(PriceType.INSTABUY, product.askLevels(), product.askSummary())
                    .apply(productId, origin);
            var bidOutcome = BookMutation.splice(PriceType.INSTASELL, product.bidLevels(), product.bidSummary())
                    .apply(productId, origin);

            if (askOutcome.changed() || bidOutcome.changed()) {
                changed.add(productId);
            }

            if (trackedProducts.contains(productId)) {
                outcomes.add(askOutcome.merge(bidOutcome));
            }
        }

        BazaarApiFetcher.markSnapshotApplied(event.getTimestamp());

        if (!outcomes.isEmpty()) {
            var settled = FillInference.settle(outcomes, origin, FillInference.Eligibility.SESSION);
            changed.addAll(settled.changedProducts());
            settled.postEvents();
        }

        if (!changed.isEmpty()) {
            new BazaarDataBatchUpdateEvent(changed, origin).post(BazaarUtils.EVENT_BUS);

            LOG.debug("API snapshot ts={}: {} product(s) changed", TimeUtil.localTime(event.getTimestamp()), changed.size());
        }
    }

    private static @NotNull Set<String> openOrderProducts() {
        var allKnown = UserOrdersStorage.allKnown();
        if (allKnown.isEmpty()) return Set.of();

        Set<String> products = null;
        for (var orders : allKnown.values()) {
            for (Order order : orders) {
                if (!order.isOpen()) continue;
                if (products == null) products = new HashSet<>();
                products.add(order.productId());
            }
        }

        return products != null ? products : Set.of();
    }
}
