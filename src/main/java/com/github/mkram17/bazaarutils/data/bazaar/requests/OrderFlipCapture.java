package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.misc.NotificationType;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.TransactionPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.Optional;
import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Flip}: parses the closing flip-price sign
 * alongside the focused buy order in {@link HandledOrderAPI} and submits directly to the
 * {@link OrderRequestAPI} outbox, aborting on venue rejection.
 *
 * <p>Runs on {@link ScreenChangeEvent.Pre} (after {@link ScreenManager}'s {@link Priority#FIRST}
 * handler), strictly before {@link HandledOrderAPI} clears focus on {@link ScreenChangeEvent.Post}.
 */
@Module
public final class OrderFlipCapture extends BUListener {

    @Subscription(priority = Priority.NORMAL)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(value = BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT, previous = true)
    private void onFlipPriceInputClosed(ScreenChangeEvent.Pre event) {
        ScreenContext context = ScreenManager.getInstance().find(event.getOldScreen()).orElse(null);

        Optional<Double> priceInput = Optional.ofNullable(context)
                .flatMap(TransactionPageLayout::getFlipSignLines)
                .flatMap(TransactionConfirmationParser::parseFlipPrice);

        Optional<Order> matchedBuy = HandledOrderAPI.get()
                .filter(Order::isFlippable);

        if (priceInput.isEmpty() || matchedBuy.isEmpty()) {
            Util.logMessage("Flip price sign closed without submission (price=%s matchedBuy=%s)"
                    .formatted(priceInput, matchedBuy));
            return;
        }

        Order buy = matchedBuy.get();
        double sellPrice = priceInput.get();

        PlayerActionUtil.notifyAll("Flip price captured: %s %dx@%.4f".formatted(
                buy.productId(), buy.unclaimedFilled(), sellPrice), NotificationType.GUI);

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return;

        OrderRequestAPI.submit(key, new OrderRequest.Flip(
                UUID.randomUUID(), System.currentTimeMillis(), buy, sellPrice));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onFlipPriceTooLow(BazaarChatEvent.Error.FlipPriceTooLow event) {
        ProfileKey.current()
                .flatMap(key -> OrderRequestAPI.abort(key, OrderRequest.Flip.class))
                .ifPresent(aborted -> Util.logMessage("Aborted flip request (%s): %s"
                        .formatted(event.message, aborted.describe())));
    }
}
