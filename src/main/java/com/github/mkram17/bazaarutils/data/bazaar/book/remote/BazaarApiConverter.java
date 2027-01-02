package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent;
import com.github.mkram17.bazaarutils.mixins.accessors.SkyBlockBazaarReplyAccessor;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import net.hypixel.api.reply.skyblock.SkyBlockBazaarReply;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Converts a raw {@link net.hypixel.api.reply.skyblock.SkyBlockBazaarReply} into an
 * {@link com.github.mkram17.bazaarutils.events.bazaar.remote.ApiSnapshotEvent}.
 *
 * <p>Hypixel's reply uses {@code buy*} for sell offers (asks) and {@code sell*} for
 * buy orders (bids) — the naming is from the market-taker's perspective. The conversion
 * maps them to {@link ProductSnapshot#askLevels()}/{@link ProductSnapshot#askSummary()}
 * and {@link ProductSnapshot#bidLevels()}/{@link ProductSnapshot#bidSummary()} respectively,
 * validating each level and pre-sorting asks ascending and bids descending once off-thread.
 */
@NullMarked
public final class BazaarApiConverter {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarApiConverter.class);

    private static final Duration MALFORMED_LOG_INTERVAL = Duration.ofSeconds(60);

    private BazaarApiConverter() {}

    public static ApiSnapshotEvent convert(SkyBlockBazaarReply reply) {
        long timestamp = ((SkyBlockBazaarReplyAccessor) reply).bazaarutils$getLastUpdated();
        BazaarDataOrigin.ApiSnapshot origin = new BazaarDataOrigin.ApiSnapshot(timestamp);

        Map<String, SkyBlockBazaarReply.Product> products = reply.getProducts();

        LOG.trace("Converting API reply — ts={} products={}", TimeUtil.localTime(timestamp), products != null ? products.size() : 0);

        Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> batch = transformProducts(products, origin);

        return new ApiSnapshotEvent(batch, origin);
    }

    private static Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> transformProducts(
            @Nullable Map<@Nullable String, SkyBlockBazaarReply.@Nullable Product> products,
            BazaarDataOrigin.ApiSnapshot origin) {
        if (products == null || products.isEmpty()) return ImmutableMap.of();

        var builder = ImmutableMap.<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>>builderWithExpectedSize(products.size());

        for (var entry : products.entrySet()) {
            String key = entry.getKey();
            SkyBlockBazaarReply.Product data = entry.getValue();
            if (key == null || data == null) continue;

            SkyBlockBazaarReply.Product.Status quickStatus = data.getQuickStatus();
            builder.put(key, new ProductSnapshot<>(
                    toPriceLevels(key, data.getBuySummary(), origin, PriceType.INSTABUY),
                    toPriceLevels(key, data.getSellSummary(), origin, PriceType.INSTASELL),
                    toAskSummary(quickStatus, origin),
                    toBidSummary(quickStatus, origin)
            ));
        }

        return builder.buildOrThrow();
    }

    private static ProductData.@Nullable Summary toAskSummary(
            SkyBlockBazaarReply.Product.@Nullable Status status,
            BazaarDataOrigin.ApiSnapshot origin
    ) {
        if (status == null) return null;

        return new ProductData.Summary(
                status.getBuyPrice(),
                Math.max(0L, status.getBuyVolume()),
                Math.max(0L, status.getBuyMovingWeek()),
                Math.max(0L, status.getBuyOrders()),
                origin
        );
    }

    private static ProductData.@Nullable Summary toBidSummary(
            SkyBlockBazaarReply.Product.@Nullable Status status,
            BazaarDataOrigin.ApiSnapshot origin
    ) {
        if (status == null) return null;

        return new ProductData.Summary(
                status.getSellPrice(),
                Math.max(0L, status.getSellVolume()),
                Math.max(0L, status.getSellMovingWeek()),
                Math.max(0L, status.getSellOrders()),
                origin
        );
    }

    private static ImmutableList<PriceLevel<BazaarDataOrigin.ApiSnapshot>> toPriceLevels(
            String productId,
            @Nullable List<SkyBlockBazaarReply.Product.@Nullable Summary> summaries,
            BazaarDataOrigin.ApiSnapshot origin,
            PriceType type) {
        if (summaries == null || summaries.isEmpty()) return ImmutableList.of();

        boolean ascending = type == PriceType.INSTABUY;
        List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> valid = new ArrayList<>(summaries.size());
        boolean sorted = true;
        double prevPrice = 0.0;

        for (var summary : summaries) {
            if (summary == null) continue;

            double price = summary.getPricePerUnit();
            long amount = summary.getAmount();
            long orders = summary.getOrders();
            if (!Double.isFinite(price) || price <= 0.0 || amount < 0L || orders < 0L) {
                LOG.warnThrottled("bazaar-api-malformed-level", MALFORMED_LOG_INTERVAL,
                        "Dropped malformed {} summary level for {}: price={} amount={} orders={}",
                        type, productId, price, amount, orders);
                continue;
            }

            if (!valid.isEmpty()) {
                int cmp = Double.compare(prevPrice, price);
                if (ascending ? cmp >= 0 : cmp <= 0) {
                    sorted = false;
                }
            }

            prevPrice = price;

            valid.add(new PriceLevel<>(
                    price,
                    amount,
                    (int) Math.min(orders, Integer.MAX_VALUE),
                    origin
            ));
        }

        if (valid.isEmpty()) return ImmutableList.of();

        if (!sorted) {
            valid.sort((left, right) -> ascending
                    ? Double.compare(left.pricePerUnit(), right.pricePerUnit())
                    : Double.compare(right.pricePerUnit(), left.pricePerUnit()));
        }

        return ImmutableList.copyOf(valid);
    }
}
