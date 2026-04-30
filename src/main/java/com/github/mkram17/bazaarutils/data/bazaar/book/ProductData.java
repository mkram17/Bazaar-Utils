package com.github.mkram17.bazaarutils.data.bazaar.book;

import lombok.Getter;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ProductData {
    @Getter
    private final String productId;
    private final List<ProductOrder> productBuyOrders;
    private final List<ProductOrder> productSellOrders;

    public ProductData(@NotNull String productId, @NotNull List<ProductOrder> productBuyOrders, @NotNull List<ProductOrder> productSellOrders) {
        this.productId = productId;
        this.productBuyOrders = new ArrayList<>(productBuyOrders);
        this.productSellOrders = new ArrayList<>(productSellOrders);
    }

    public @NotNull List<ProductOrder> getBuyOrders() {
        return Collections.unmodifiableList(productBuyOrders);
    }

    public @NotNull List<ProductOrder> getSellOrders() {
        return Collections.unmodifiableList(productSellOrders);
    }
}
