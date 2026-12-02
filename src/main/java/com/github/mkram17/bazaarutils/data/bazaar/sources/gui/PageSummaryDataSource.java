package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DataSource;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageSummaryParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.ProductPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.List;
import java.util.OptionalDouble;

@DataSource
public final class PageSummaryDataSource extends BUListener {
    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.PRODUCT_PAGE)
    public void onContainerLoaded(ContainerLoadedEvent event) {
        var origin = new BazaarDataOrigin.PageSummary(System.currentTimeMillis());

        ScreenContext context = event.asContext();

        var productInfo = ProductPageLayout.getDisplayProductInfo(context).orElse(null);
        if (productInfo == null) return;

        String productId = productInfo.getProductId();

        ItemInfo buyItem = ProductPageLayout.getCreateBuyOrderItem(context).orElse(null);
        ItemInfo sellItem = ProductPageLayout.getCreateSellOfferItem(context).orElse(null);
        if (buyItem == null || sellItem == null) return;

        var parsed = PageSummaryParser.parseItemPage(buyItem, sellItem);

        var asks = parsed.askLevels().stream()
                .map(level -> new PriceLevel<>(level.pricePerUnit(), level.volume(), level.orderCount(), origin))
                .toList();

        var bids = parsed.bidLevels().stream()
                .map(level -> new PriceLevel<>(level.pricePerUnit(), level.volume(), level.orderCount(), origin))
                .toList();

        // Always splice even when empty — an empty exhaustive page proves stale levels gone.
        var outcome = BookMutation.splice(PriceType.INSTABUY, asks)
                .then(BookMutation.splice(PriceType.INSTASELL, bids))
                .apply(productId, origin);

        var data = outcome.book();

        boolean settled = !FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.SESSION).changedProducts().isEmpty();
        boolean changed = outcome.changed() || settled;

        PlayerChat.info(
                "%s: %s — %d ask levels, %d bid levels".formatted(
                        origin.describe(),
                        productId,
                        asks.size(),
                        bids.size()
                ),
                NotificationType.GUI
        );

        if (changed) {
            new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS);
        }

        if (data != null) {
            var book = BazaarDataQuery.of(data);
            Util.logMessage(
                    "%s: %s askBook=%s bidBook=%s".formatted(
                            origin.describe(),
                            productId,
                            formatBestPrice(book.asks().bestPrice()),
                            formatBestPrice(book.bids().bestPrice())
                    )
            );
        }
    }

    private static String formatBestPrice(OptionalDouble price) {
        return price.isPresent() ? String.valueOf(price.getAsDouble()) : "N/A";
    }
}
