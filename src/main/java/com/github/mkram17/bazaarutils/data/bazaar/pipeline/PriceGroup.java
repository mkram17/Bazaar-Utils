package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;

import org.jspecify.annotations.NullMarked;

@NullMarked
public record PriceGroup(PriceType type, double price) {
    /** Derives the book price group for {@code order}'s market side and unit price. */
    public static PriceGroup of(Order order) {
        return new PriceGroup(
                TransactionType.of(order.side(), TransactionType.Method.ORDER).getPriceType(),
                order.pricePerItem());
    }
}
