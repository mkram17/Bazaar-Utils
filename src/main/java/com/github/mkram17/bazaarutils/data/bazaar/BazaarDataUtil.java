package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarDataManager;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.ResourceManager;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.data.bazaar.book.remote.CustomBazaarReply;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

public class BazaarDataUtil {
    /**
     * Returns summary volume at an exact price, despite the method name suggesting order count.
     * @return zero if no price matches; empty if data or inputs are unavailable
     */
    public static @NotNull OptionalInt getOrderCountOptional(@Nullable String productId, @Nullable TransactionType transactionType, double price) {
        CustomBazaarReply reply = BazaarDataManager.getCurrentReply();

        if (transactionType == null) {
            return OptionalInt.empty();
        }

        PriceType priceType = transactionType.getPriceType();

        if (reply == null || productId == null || priceType == null) {
            return OptionalInt.empty();
        }

        try {
            ProductData product = reply.getProduct(productId);

            if (product == null) {
                return OptionalInt.empty();
            }

            List<ProductOrder> list = switch (priceType) {
                case INSTABUY -> product.getBuyOrders();
                case INSTASELL -> product.getSellOrders();
            };

            if (list == null) {
                return OptionalInt.empty();
            }

            for (ProductOrder s : list) {
                if (Double.compare(s.pricePerUnit(), price) == 0) {
                    return OptionalInt.of((int) s.volume());
                }
            }

            return OptionalInt.of(0);
        } catch (Exception e) {
            Util.notifyError("Error in getOrderCountOptional for productId=" + productId, e);

            return OptionalInt.empty();
        }
    }

    /**
     * Finds the top price in the cached snapshot; missing or empty summaries yield zero.
     *
     * @param productId       the bazaar product ID to look up
     * @param transactionType the transaction type whose {@link PriceType} controls which summary is queried
     * @return an {@link OptionalDouble} containing the resolved price per unit, or empty if unavailable
     */
    public static @NotNull OptionalDouble findItemPriceOptional(@Nullable String productId, @Nullable TransactionType transactionType) {
        CustomBazaarReply reply = BazaarDataManager.getCurrentReply();
        if (transactionType == null) {
            return OptionalDouble.empty();
        }

        PriceType priceType = transactionType.getPriceType();

        if (reply == null || productId == null || priceType == null) {
            return OptionalDouble.empty(); //TODO maybe throw error here instead. Needs testing to make sure it doesn't happen too frequently or at times where it is expected behavior
        }

        try {
            ProductData product = reply.getProduct(productId);

            if (product == null) {
                return OptionalDouble.empty();
            }

            return switch (priceType) {
                case INSTABUY -> {
                    List<ProductOrder> buySummary = product.getBuyOrders();

                    if (buySummary == null || buySummary.isEmpty()) {
                        yield OptionalDouble.of(0.0);
                    }

                    yield OptionalDouble.of(buySummary.getFirst().pricePerUnit());
                }
                case INSTASELL -> {
                    List<ProductOrder> sellSummary = product.getSellOrders();

                    if (sellSummary == null || sellSummary.isEmpty()) {
                        yield OptionalDouble.of(0.0);
                    }

                    yield OptionalDouble.of(sellSummary.getFirst().pricePerUnit());
                }
            };
        } catch (Exception e) {
            Util.notifyError("Error in findItemPriceOptional for productId=" + productId, e);

            return OptionalDouble.empty();
        }
    }


    /**
     * Checks whether the provided string is a known bazaar product ID.
     * Uses in-memory data only (current reply + conversion cache).
     */
    public static boolean isValidProductId(@Nullable String productId) {
        if (productId == null || productId.isBlank()) {
            return false;
        }

        CustomBazaarReply reply = BazaarDataManager.getCurrentReply();
        if (reply != null && reply.getProduct(productId) != null) {
            return true;
        }

        ResourceManager.ensureConversionsLoaded();
        return ResourceManager.getNameToProductIdCache().containsValue(productId);
    }

    /** Looks up a case-insensitive display name without trimming; unknown names return empty. */
    public static @NotNull Optional<String> findProductIdOptional(@Nullable String naturalName) {
        if (naturalName == null || naturalName.isBlank()) {
            return Optional.empty();
        }

        ResourceManager.ensureConversionsLoaded();

        return Optional.ofNullable(ResourceManager.getNameToProductIdCache().get(naturalName.toLowerCase(Locale.ROOT)));
    }
}
