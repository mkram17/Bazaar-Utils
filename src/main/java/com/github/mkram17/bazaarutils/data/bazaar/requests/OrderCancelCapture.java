package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.inventory.ChestMenu;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Cancel}: promotes the focused order in
 * {@link HandledOrderAPI} into the {@link OrderRequestAPI} outbox when the player clicks Cancel
 * inside an Options menu, and aborts the in-flight request on venue rejection.
 */
@Module
public final class OrderCancelCapture extends BUListener implements ScreenConstrained {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDER_OPTIONS);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onCancelClick(@NotNull SlotInteractionEvent event) {
        if (!event.isContainerClick()) return;

        ScreenContext context = ScreenManager.getInstance().current().orElse(null);
        if (context == null) return;

        @SuppressWarnings("unchecked")
        Container container = ((AbstractContainerScreen<ChestMenu>) context.screen()).getMenu().getContainer();
        int clickedSlot = event.getSlot().getContainerSlot();

        CancelClickMatch match = findCancelSlotMatch(container, clickedSlot);
        if (match == null) return;

        Order focused = HandledOrderAPI.get().orElse(null);
        if (focused == null) {
            Util.logMessage("OrderCancelCapture: cancel click dropped (no-focused-order)");

            return;
        }

        OrderRequest.CancelHint rejectionHint = match.rejectionHint();
        if (rejectionHint == null && !focused.isCancellable()) {
            Util.logMessage("OrderCancelCapture: cancel click captured despite non-cancellable order state: " + focused.describe());
            rejectionHint = OrderRequest.CancelHint.UNCLAIMED_GOODS;
        } else if (rejectionHint != null) {
            Util.logMessage("OrderCancelCapture: cancel click captured with UI hint (%s): %s"
                    .formatted(rejectionHint.describe(), focused.describe()));
        }

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) {
            Util.logMessage("OrderCancelCapture: cancel click dropped (no-profile)");

            return;
        }

        OrderRequestAPI.submit(key, new OrderRequest.Cancel(
                UUID.randomUUID(), System.currentTimeMillis(), focused, rejectionHint));
    }

    private record CancelClickMatch(OrderRequest.@Nullable CancelHint rejectionHint) {}

    private static @Nullable CancelClickMatch findCancelSlotMatch(@NotNull Container container, int clickedSlot) {
        if (matchesSlot(container, BazaarSlots.ORDER_OPTIONS.CANCEL_FILLED_BUY_ORDER.slot, clickedSlot)) {
            return new CancelClickMatch(OrderRequest.CancelHint.UNCLAIMED_GOODS);
        }

        if (matchesSlot(container, BazaarSlots.ORDER_OPTIONS.CANCEL_UNFILLED_BUY_ORDER.slot, clickedSlot)
                || matchesSlot(container, BazaarSlots.ORDER_OPTIONS.CANCEL_SELL_OFFER.slot, clickedSlot)) {
            return new CancelClickMatch(null);
        }

        return null;
    }

    private static boolean matchesSlot(@NotNull Container container, @NotNull BazaarSlots.BazaarSlot slot, int clickedSlot) {
        ItemInfo item = SlotLookup.getInventoryItem(container, slot).orElse(null);
        return item != null && item.slotIndex() == clickedSlot;
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onCancelRejected(@NotNull OrderRejectionEvent.Cancel event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Cancel.class, event.message));
    }
}
