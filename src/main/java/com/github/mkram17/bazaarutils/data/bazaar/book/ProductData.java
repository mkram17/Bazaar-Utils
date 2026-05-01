package com.github.mkram17.bazaarutils.data.bazaar.book;

import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ProductData {
    @Getter
    private final String productId;
    private final List<PriceLevel> productBuyOrders;
    private final List<PriceLevel> productSellOrders;

    public ProductData(@NotNull String productId, @NotNull List<PriceLevel> productBuyOrders, @NotNull List<PriceLevel> productSellOrders) {
        this.productId = productId;
        this.productBuyOrders = new ArrayList<>(productBuyOrders);
        this.productSellOrders = new ArrayList<>(productSellOrders);
    }

    public @NotNull List<PriceLevel> getBuyOrders() {
        return Collections.unmodifiableList(productBuyOrders);
    }

    public @NotNull List<PriceLevel> getSellOrders() {
        return Collections.unmodifiableList(productSellOrders);
    }
}
