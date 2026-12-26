package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.FlipAllowedUnitPriceEvent;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedFlipPrice;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import org.jetbrains.annotations.NotNull;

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
public final class OrderFlipCapture extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderFlipCapture.class);

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.NORMAL)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true, previous = true)
    private void onFlipPriceInputClosed(@NotNull ScreenChangeEvent.Pre event) {
        ScreenContext context = ScreenManager.getInstance().find(event.getOldScreen()).orElse(null);

        ParsedFlipPrice parsedPrice = Optional.ofNullable(context)
                .flatMap(OrderOptionsLayouts.FlipPriceSign.INSTANCE::readLines)
                .map(TransactionConfirmationParser::parseFlipPrice)
                .orElse(ParsedFlipPrice.Empty.INSTANCE);

        Optional<Order> matchedBuy = HandledOrderAPI.get()
                .filter(Order::isFlippable);

        if (!(parsedPrice instanceof ParsedFlipPrice.Submitted submittedPrice) || matchedBuy.isEmpty()) {
            LOG.debug("Flip price sign closed without submission (price={} matchedBuy={})",
                    parsedPrice.describe(), matchedBuy);
            return;
        }

        Order buy = matchedBuy.get();

        LOG.debug("Flip price captured: {} {}x@{}",
                buy.productId(), buy.unclaimedFilled(), submittedPrice.describe());

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return;

        OrderRequestAPI.submit(key, new OrderRequest.Flip(
                UUID.randomUUID(), System.currentTimeMillis(), buy, submittedPrice));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onFlipRejected(@NotNull OrderRejectionEvent.Flip event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Flip.class, event.message));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onFlipAllowedUnitPrice(@NotNull FlipAllowedUnitPriceEvent event) {
        LOG.debug("Flip rejection allowed unit price hint: {} ({})",
                Describable.price(event.allowedPrice), event.message);
    }
}
