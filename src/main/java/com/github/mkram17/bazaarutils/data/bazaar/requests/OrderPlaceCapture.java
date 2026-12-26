package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.TransactionPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Place}: promotes the pre-submit ticket staged
 * in {@link TransactionAPI} into the {@link OrderRequestAPI} outbox on confirmation click, and
 * aborts the in-flight request on venue rejection.
 */
@Module
public final class OrderPlaceCapture extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderPlaceCapture.class);

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(
            BazaarScreenType.BUY_ORDER_CONFIRMATION,
            BazaarScreenType.SELL_OFFER_CONFIRMATION);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onConfirmClick(@NotNull SlotInteractionEvent event) {
        if (!event.isContainerClick()) return;

        ScreenContext context = ScreenManager.getInstance().current().orElse(null);
        if (context == null) return;

        ItemInfo confirmItem = TransactionPageLayout.getConfirmItem(context).orElse(null);
        if (confirmItem == null || confirmItem.slotIndex() != event.getSlot().getContainerSlot()) return;

        TransactionType.Side side = context.is(BazaarScreenType.BUY_ORDER_CONFIRMATION)
                ? TransactionType.Side.BUY
                : TransactionType.Side.SELL;

        ParsedConfirmation.Submitted staged = TransactionAPI.get().orElse(null);
        ParsedConfirmation.Submitted confirmation = staged != null
                ? staged
                : (TransactionConfirmationParser.parse(side, confirmItem) instanceof ParsedConfirmation.Submitted fallback
                        ? fallback
                        : null);
        if (confirmation == null) {
            LOG.debug("Confirm click dropped (unparseable-confirmation)");

            return;
        }

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) {
            LOG.debug("Confirm click dropped (no-profile)");

            return;
        }

        OrderRequestAPI.submit(key, new OrderRequest.Place(UUID.randomUUID(), System.currentTimeMillis(), confirmation));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onPlacementRejected(@NotNull OrderRejectionEvent.Placement event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Place.class, event.message));
    }
}
