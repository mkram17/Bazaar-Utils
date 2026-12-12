package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import org.jetbrains.annotations.NotNull;

public record PriceGroup(@NotNull PriceType type, double price) {
    /** Derives the book price group for {@code order}'s market side and unit price. */
    public static @NotNull PriceGroup of(@NotNull Order order) {
        return new PriceGroup(
                TransactionType.of(order.side(), TransactionType.Method.ORDER).getPriceType(),
                order.pricePerItem());
    }
}
