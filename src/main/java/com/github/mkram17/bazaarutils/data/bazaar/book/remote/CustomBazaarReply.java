package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductOrder;
import lombok.Getter;
import net.hypixel.api.reply.AbstractReply;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

public class CustomBazaarReply extends AbstractReply {
    @Getter
    private final long lastUpdated;
    @Getter
    private final Map<String, ProductOrder> products;

    public CustomBazaarReply(long lastUpdated, @NotNull Map<String, ProductOrder> products) {
        this.lastUpdated = lastUpdated;
        this.products = products;
    }

    public @NotNull ProductOrder getProduct(@NotNull String productId) {
        return products.get(productId);
    }
}
