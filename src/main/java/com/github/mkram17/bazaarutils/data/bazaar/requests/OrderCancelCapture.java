package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.BazaarChatEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.ChestMenu;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Cancel}: promotes the focused order in
 * {@link HandledOrderAPI} into the {@link OrderRequestAPI} outbox when the player clicks Cancel
 * inside an Options menu, and aborts the in-flight request on venue rejection.
 */
@Module
public final class OrderCancelCapture extends BUListener {

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen({BazaarScreenType.PENDING_BUY_ORDER_OPTIONS, BazaarScreenType.SELL_OFFER_OPTIONS})
    private void onCancelClick(SlotInteractionEvent event) {
        if (!event.isContainerClick()) return;

        ScreenContext context = ScreenManager.getInstance().current().orElse(null);
        if (context == null) return;

        BazaarSlots.BazaarSlot cancelSlot;
        if (context.is(BazaarScreenType.PENDING_BUY_ORDER_OPTIONS)) {
            cancelSlot = BazaarSlots.ORDER_OPTIONS.CANCEL_UNFILLED_BUY_ORDER.slot;
        } else if (context.is(BazaarScreenType.SELL_OFFER_OPTIONS)) {
            cancelSlot = BazaarSlots.ORDER_OPTIONS.CANCEL_SELL_OFFER.slot;
        } else {
            return;
        }

        @SuppressWarnings("unchecked")
        ChestMenu chest = ((AbstractContainerScreen<ChestMenu>) context.screen()).getMenu();

        ItemInfo cancelItem = SlotLookup.getInventoryItem(chest.getContainer(), cancelSlot).orElse(null);
        if (cancelItem == null || cancelItem.slotIndex() != event.getSlot().getContainerSlot()) return;

        Order focused = HandledOrderAPI.get().orElse(null);
        if (focused == null) {
            Util.logMessage("OrderCancelCapture: cancel click dropped (no-focused-order)");

            return;
        }
        if (!focused.isCancellable()) {
            Util.logMessage("OrderCancelCapture: cancel click dropped (not-cancellable): " + focused.describe());

            return;
        }

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) {
            Util.logMessage("OrderCancelCapture: cancel click dropped (no-profile)");

            return;
        }

        Order target = focused;

        OrderRequestAPI.submit(key, new OrderRequest.Cancel(UUID.randomUUID(), System.currentTimeMillis(), target));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onUnclaimedGoodsOnCancel(BazaarChatEvent.Error.UnclaimedGoodsOnCancel event) {
        ProfileKey.current()
                .flatMap(key -> OrderRequestAPI.abort(key, OrderRequest.Cancel.class))
                .ifPresent(aborted -> Util.logMessage("Aborted cancel request (%s): %s"
                        .formatted(event.message, aborted.describe())));
    }
}
