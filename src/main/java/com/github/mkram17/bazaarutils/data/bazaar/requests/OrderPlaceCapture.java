package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.TransactionPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Place}: promotes the pre-submit ticket staged
 * in {@link TransactionAPI} into the {@link OrderRequestAPI} outbox on confirmation click, and
 * aborts the in-flight request on venue rejection.
 */
@Module
public final class OrderPlaceCapture extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderPlaceCapture.class);

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen({BazaarScreenType.BUY_ORDER_CONFIRMATION, BazaarScreenType.SELL_OFFER_CONFIRMATION})
    private void onConfirmClick(SlotInteractionEvent event) {
        if (!event.isContainerClick()) return;

        ScreenContext context = ScreenManager.getInstance().current().orElse(null);
        if (context == null) return;

        ItemInfo confirmItem = TransactionPageLayout.getConfirmItem(context).orElse(null);
        if (confirmItem == null || confirmItem.slotIndex() != event.getSlot().getContainerSlot()) return;

        OrderInfo info = TransactionAPI.get()
                .or(() -> context.is(BazaarScreenType.BUY_ORDER_CONFIRMATION) // fallback parse in cases where the user manages to interact with the slot prior to containerloadedevent triggering the above api
                        ? TransactionConfirmationParser.parseBuyOrder(confirmItem)
                        : TransactionConfirmationParser.parseSellOffer(confirmItem))
                .orElse(null);
        if (info == null) {
            LOG.debug("Confirm click dropped (no-staged-info)");

            return;
        }

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) {
            LOG.debug("Confirm click dropped (no-profile)");

            return;
        }

        OrderRequestAPI.submit(key, new OrderRequest.Place(UUID.randomUUID(), System.currentTimeMillis(), info));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onPriceNotCompetitive(BazaarChatEvent.Error.PlacementPriceNotCompetitive event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Place.class, event.message));
    }
}
