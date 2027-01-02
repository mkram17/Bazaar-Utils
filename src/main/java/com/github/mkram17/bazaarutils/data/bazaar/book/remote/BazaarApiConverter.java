package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.SkyBlockBazaarReplyAccessor;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Converts a raw {@link net.hypixel.api.reply.skyblock.SkyBlockBazaarReply} into an
 * {@link com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent}.
 *
 * <p>Hypixel's reply uses {@code buy*} for sell offers (asks) and {@code sell*} for
 * buy orders (bids) — the naming is from the market-taker's perspective. The conversion
 * maps them to {@link ProductSnapshot#askLevels()}/{@link ProductSnapshot#askSummary()}
 * and {@link ProductSnapshot#bidLevels()}/{@link ProductSnapshot#bidSummary()} respectively.
 */
@NullMarked
public final class BazaarApiConverter {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarApiConverter.class);

    private BazaarApiConverter() {}

    public static ApiSnapshotEvent convert(SkyBlockBazaarReply reply) {
        long timestamp = ((SkyBlockBazaarReplyAccessor) reply).bazaarutils$getLastUpdated();
        BazaarDataOrigin.ApiSnapshot origin = new BazaarDataOrigin.ApiSnapshot(timestamp);

        Map<String, SkyBlockBazaarReply.Product> products = reply.getProducts();

        LOG.trace("Converting API reply — ts={} products={}", TimeUtil.localTime(timestamp), products != null ? products.size() : 0);

        Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> batch = transformProducts(products, origin);

        return new ApiSnapshotEvent(batch, origin);
    }

    private static Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> transformProducts(@Nullable Map<String, SkyBlockBazaarReply.Product> products, BazaarDataOrigin.ApiSnapshot origin) {
        if (products == null || products.isEmpty()) return ImmutableMap.of();

        var builder = ImmutableMap.<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>>builderWithExpectedSize(products.size());

        for (var entry : products.entrySet()) {
            String key = entry.getKey();
            SkyBlockBazaarReply.Product data = entry.getValue();
            if (key == null || data == null) continue;

            SkyBlockBazaarReply.Product.Status quickStatus = data.getQuickStatus();
            builder.put(key, new ProductSnapshot<>(
                    toPriceLevels(data.getBuySummary(), origin),
                    toPriceLevels(data.getSellSummary(), origin),
                    toAskSummary(quickStatus, origin),
                    toBidSummary(quickStatus, origin)
            ));
        }

        return builder.buildOrThrow();
    }

    private static ProductData.@Nullable Summary toAskSummary(SkyBlockBazaarReply.@Nullable Product.Status status, BazaarDataOrigin.ApiSnapshot origin) {
        if (status == null) return null;

        return new ProductData.Summary(
                sanitizePrice(status.getBuyPrice()),
                Math.max(0L, status.getBuyVolume()),
                Math.max(0L, status.getBuyMovingWeek()),
                Math.max(0L, status.getBuyOrders()),
                origin
        );
    }

    private static ProductData.@Nullable Summary toBidSummary(SkyBlockBazaarReply.@Nullable Product.Status status, BazaarDataOrigin.ApiSnapshot origin) {
        if (status == null) return null;

        return new ProductData.Summary(
                sanitizePrice(status.getSellPrice()),
                Math.max(0L, status.getSellVolume()),
                Math.max(0L, status.getSellMovingWeek()),
                Math.max(0L, status.getSellOrders()),
                origin
        );
    }

    private static double sanitizePrice(double price) {
        return Double.isFinite(price) && price > 0.0 ? price : 0.0;
    }

    private static ImmutableList<PriceLevel<BazaarDataOrigin.ApiSnapshot>> toPriceLevels(@Nullable List<SkyBlockBazaarReply.Product.Summary> summaries, BazaarDataOrigin.ApiSnapshot origin) {
        if (summaries == null || summaries.isEmpty()) return ImmutableList.of();

        var builder = ImmutableList.<PriceLevel<BazaarDataOrigin.ApiSnapshot>>builderWithExpectedSize(summaries.size());
        for (var summary : summaries) {
            builder.add(new PriceLevel<>(
                    summary.getPricePerUnit(),
                    summary.getAmount(),
                    (int) Math.clamp(summary.getOrders(), 0L, Integer.MAX_VALUE),
                    origin
            ));
        }

        return builder.build();
    }
}
