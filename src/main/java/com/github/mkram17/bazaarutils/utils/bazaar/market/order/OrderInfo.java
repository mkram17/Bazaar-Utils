package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;

import org.jspecify.annotations.NullMarked;

import java.util.Optional;

/**
 * Immutable snapshot of one Bazaar order interaction: product display name, product ID,
 * side, unit {@link PriceInfo} (exact or total-derived), and volume.
 */
@NullMarked
@GenerateCodec
public record OrderInfo(
        String name,
        String productId,
        TransactionType.Side side,
        PriceInfo price,
        int volume
) implements ProductInfo, Describable {

    public static Optional<OrderInfo> of(Order order) {
        return ProductInfo.fromProductId(order.productId())
                .map(info -> new OrderInfo(info.getName(), order.productId(), order.side(), order.price(), order.originalAmount()));
    }

    /**
     * Resolves {@code productDisplayName} to a product ID via {@link ProductInfo#fromDisplayName}
     * and constructs an instance using the canonical display name. Returns empty when unknown.
     */
    public static Optional<OrderInfo> of(
            String productDisplayName,
            TransactionType.Side side,
            double pricePerItem,
            int volume,
            boolean priceExact) {
        return ProductInfo.fromDisplayName(productDisplayName)
                .map(info -> new OrderInfo(info.getName(), info.getProductId(), side, PriceInfo.of(pricePerItem, volume, priceExact), volume));
    }

    /** Constructs directly from a known product ID, bypassing name resolution. */
    public static OrderInfo of(
            String name,
            String productId,
            TransactionType.Side side,
            double pricePerItem,
            int volume,
            boolean priceExact) {
        return new OrderInfo(name, productId, side, PriceInfo.of(pricePerItem, volume, priceExact), volume);
    }

    @Override
    public String getProductId() {
        return productId;
    }

    @Override
    public String getName() {
        return name;
    }

    public TransactionType getTransaction() {
        return TransactionType.of(side, TransactionType.Method.ORDER);
    }

    public double getPricePerItem() {
        return price.pricePerItem();
    }

    public int getVolume() {
        return volume;
    }

    public boolean isPriceExact() {
        return price.isExact();
    }

    @Override
    public String describe() {
        return "%s %s %dx@%s".formatted(productId, side, volume, price.describe());
    }
}
