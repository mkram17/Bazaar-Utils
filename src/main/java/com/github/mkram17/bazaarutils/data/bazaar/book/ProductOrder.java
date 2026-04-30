package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.*;
import org.jetbrains.annotations.NotNull;

public record ProductOrder(@NotNull PriceType priceType, double pricePerUnit, long volume, long numOrders) {

    public boolean hasOrders() {
        return numOrders > 0 && pricePerUnit > 0;
    }

    public boolean equalsOrder(@NotNull Order order) {
        return order.getTransactionType().getPriceType() == priceType && order.getPricePerItem() == pricePerUnit && order.getVolume() == volume;
    }
}
