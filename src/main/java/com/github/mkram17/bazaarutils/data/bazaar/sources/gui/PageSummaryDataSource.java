package com.github.mkram17.bazaarutils.data.bazaar.sources.gui;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataSource;
import com.github.mkram17.bazaarutils.data.bazaar.DataSource;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.FillInference;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageSummaryParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.List;
import java.util.OptionalDouble;
import java.util.function.LongSupplier;

@DataSource
public final class PageSummaryDataSource implements BazaarDataSource {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PageSummaryDataSource.class);

    private final @NotNull LongSupplier clock;

    public PageSummaryDataSource() {
        this(System::currentTimeMillis);
    }

    PageSummaryDataSource(@NotNull LongSupplier clock) {
        this.clock = clock;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.PRODUCT_PAGE)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        var origin = new BazaarDataOrigin.PageSummary(clock.getAsLong());

        ScreenContext context = event.asContext();

        var productInfo = ProductLayouts.Page.displayProduct(context).orElse(null);
        if (productInfo == null) return;

        String productId = productInfo.getProductId();

        ItemInfo buyItem = ProductLayouts.Page.INSTANCE.resolve(context, ProductLayouts.Page.CREATE_BUY_ORDER).orElse(null);
        ItemInfo sellItem = ProductLayouts.Page.INSTANCE.resolve(context, ProductLayouts.Page.CREATE_SELL_OFFER).orElse(null);
        if (buyItem == null || sellItem == null) return;

        var parsed = PageSummaryParser.parseItemPage(buyItem, sellItem);

        var asks = parsed.askLevels().stream()
                .map(level -> level.toPriceLevel(origin))
                .toList();

        var bids = parsed.bidLevels().stream()
                .map(level -> level.toPriceLevel(origin))
                .toList();

        // Always splice even when empty — an empty exhaustive page proves stale levels gone.
        var outcome = BookMutation.splice(PriceType.INSTABUY, asks)
                .then(BookMutation.splice(PriceType.INSTASELL, bids))
                .apply(productId, origin);

        var data = outcome.book();

        var settled = FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.SESSION);
        settled.postEvents();
        boolean changed = outcome.changed() || !settled.changedProducts().isEmpty();

        LOG.debug("{}: {} ask levels, {} bid levels",
                productId,
                asks.size(),
                bids.size());

        if (changed) {
            new BazaarDataUpdateEvent(productId, origin).post(BazaarUtils.EVENT_BUS);
        }

        if (data != null && LOG.isTraceEnabled()) {
            var book = BazaarDataQuery.of(data);
            LOG.trace("{}: askBook={} bidBook={}",
                    productId,
                    formatBestPrice(book.asks().bestPrice()),
                    formatBestPrice(book.bids().bestPrice()));
        }
    }

    private static @NotNull String formatBestPrice(@NotNull OptionalDouble price) {
        return price.isPresent() ? String.valueOf(price.getAsDouble()) : "N/A";
    }
}
