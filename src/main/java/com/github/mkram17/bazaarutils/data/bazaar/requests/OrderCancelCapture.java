package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.HandledOrderAPI;
import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderOptionsLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Cancel}: promotes the focused order in
 * {@link HandledOrderAPI} into the {@link OrderRequestAPI} outbox when the player clicks Cancel
 * inside an Options menu, and aborts the in-flight request on venue rejection.
 */
@Module
public final class OrderCancelCapture extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderCancelCapture.class);

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(OrderOptionsLayout.class);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onCancelClick(@NotNull ContainerActionEvent.Post event) {
        OrderOptionsLayout layout = BazaarLayouts.as(event.getScreenContext(), OrderOptionsLayout.class).orElse(null);
        if (layout == null || !layout.getCancelSpec().accepts(event.getInteraction())) return;

        Order focused = HandledOrderAPI.get().orElse(null);
        if (focused == null) {
            LOG.debug("Cancel click dropped (no-focused-order)");

            return;
        }

        OrderRequest.CancelHint rejectionHint = layout.isCancelBlockedByUnclaimedGoods()
                ? OrderRequest.CancelHint.UNCLAIMED_GOODS
                : null;
        if (rejectionHint == null && !focused.isCancellable()) {
            LOG.debug("Cancel click captured despite non-cancellable order state: {}", focused);
            rejectionHint = OrderRequest.CancelHint.UNCLAIMED_GOODS;
        } else if (rejectionHint != null) {
            LOG.debug("Cancel click captured with UI hint ({}): {}", rejectionHint.describe(), focused);
        }

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) {
            LOG.debug("Cancel click dropped (no-profile)");

            return;
        }

        OrderRequestAPI.submit(key, new OrderRequest.Cancel(
                UUID.randomUUID(), System.currentTimeMillis(), focused, rejectionHint));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onCancelRejected(@NotNull OrderRejectionEvent.Cancel event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Cancel.class, event.message));
    }
}
