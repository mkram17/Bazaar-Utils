package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrdersChangeEvent;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.data.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CompletableFuture;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

public final class OrderUtil {
    /**
     * Orders are stored per profile and are only loaded once a profile is known, so this returns an
     * empty list until then rather than {@code null}.
     */
    public static @NotNull List<Order> getUserOrders() {
        List<Order> orders = UserOrdersStorage.INSTANCE.get();

        return orders != null ? orders : List.of();
    }

    /**
     * Puts a freshly loaded profile's orders on the event bus. {@link Order#attach()} is package-private,
     * so {@link UserOrdersStorage} goes through here.
     */
    public static void attachAll(@NotNull List<Order> orders) {
        orders.forEach(Order::attach);
    }

    /**
     * Takes a profile's orders off the event bus before they are discarded. Without this they stay
     * subscribed for the rest of the session and keep notifying for a profile the player has left.
     */
    public static void detachAll(@NotNull List<Order> orders) {
        orders.forEach(Order::detach);
    }

    public static @NotNull Optional<Order> getUserOrderFromIndex(int slotIndex) {
        return getUserOrders().stream()
                .filter(order ->
                        order.getItemInfo() != null
                        && order.getItemInfo().slotIndex().equals(slotIndex))
                .findFirst();
    }

    /**
     * Opens orders after a three-second countdown; the current screen is checked only before waiting.
     */
    public static void openBazaar() {
        if (ScreenManager.getInstance().isCurrent(BazaarScreenType.values())) {
            return;
        }

        CompletableFuture.runAsync(() -> {
            for (int i = 3; i >= 1; i--) {
                try {
                    if (i == 3) {
                        PlayerActionUtil.notifyAll("Opening bazaar in 3");
                    } else {
                        PlayerActionUtil.notifyAll(String.valueOf(i));
                    }

                    Thread.sleep(1000);
                } catch (InterruptedException ex) {
                    throw new RuntimeException(ex);
                }
            }

            PlayerActionUtil.runCommand("managebazaarorders");
        });
    }

    public static void trackUserOrder(@Nullable Order order) {
        if (order == null){
            return;
        }
        if (UserOrdersStorage.INSTANCE.get() == null) {
            Util.notifyError("Cannot track order — no profile has been loaded yet", new Exception("Order tracking error"));
            return;
        }

        UserOrdersStorage.INSTANCE.edit(orders -> orders.add(order));

        // Only attached once the order is actually in the list, so a dropped write cannot leave a
        // subscribed order that nothing tracks.
        order.attach();

        PlayerActionUtil.notifyAll("Added order: § " + order, NotificationType.ORDERDATA);
        new UserOrdersChangeEvent(order, UserOrdersChangeEvent.ChangeTypes.ADD).post(EVENT_BUS);
    }

    public static double getPriceForPosition(@NotNull String productID, @NotNull PricingPosition pricingPosition, @NotNull TransactionType transactionType) {
        return getPriceForPositionOptional(productID, pricingPosition, transactionType).orElse(-1);
    }

    /**
     * Same resolution as {@link #getPriceForPosition}, but reports an unresolvable price as an
     * empty result instead of the {@code -1} sentinel — so callers that must not present or act on
     * a bogus price can tell the two apart.
     */
    public static @NotNull OptionalDouble getPriceForPositionOptional(@Nullable String productID, @Nullable PricingPosition pricingPosition, @Nullable TransactionType transactionType) {
        if (productID == null || pricingPosition == null || transactionType == null) {
            Util.notifyError("Call to OrderUtil.getPriceForPosition contained a null param", new Exception("Price resolution error"));
            return OptionalDouble.empty();
        }

        OptionalDouble marketSellPriceOpt = BazaarDataUtil.findItemPriceOptional(productID, TransactionType.of(TransactionType.Side.SELL, TransactionType.Method.ORDER));
        OptionalDouble marketBuyPriceOpt = BazaarDataUtil.findItemPriceOptional(productID, TransactionType.of(TransactionType.Side.BUY, TransactionType.Method.ORDER));

        if(marketBuyPriceOpt.isEmpty() || marketSellPriceOpt.isEmpty()) {
            Util.notifyError("Could not resolve market prices for " + productID + " when calculating price for position. Buy price present: " + marketBuyPriceOpt.isPresent() + " Sell price present: " + marketSellPriceOpt.isPresent(), new Exception("Price resolution error"));
            return OptionalDouble.empty();
        }

        double marketBuyPrice = marketBuyPriceOpt.getAsDouble();
        double marketSellPrice = marketSellPriceOpt.getAsDouble();

        return OptionalDouble.of(switch (transactionType.getPriceType()) {
            case PriceType.INSTABUY -> switch (pricingPosition) {
                case COMPETITIVE -> marketSellPrice - 0.1;
                case MATCHED -> marketSellPrice;
                case OUTBID -> marketSellPrice + 0.1;
            };
            case PriceType.INSTASELL -> switch (pricingPosition) {
                case COMPETITIVE -> marketBuyPrice + 0.1;
                case MATCHED -> marketBuyPrice;
                case OUTBID -> marketBuyPrice - 0.1;
            };
        });
    }
}
