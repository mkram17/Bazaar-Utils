package com.github.mkram17.bazaarutils.data.bazaar.book.remote;

import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import lombok.Getter;
import net.hypixel.api.reply.AbstractReply;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

public class CustomBazaarReply extends AbstractReply {
    @Getter
    private final long lastUpdated;
    @Getter
    private final Map<String, ProductData> products;

    public CustomBazaarReply(long lastUpdated, @NotNull Map<String, ProductData> products) {
        this.lastUpdated = lastUpdated;
        this.products = products;
    }

    public @NotNull ProductData getProduct(@NotNull String productId) {
        return products.get(productId);
    }
}
