package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.TransactionAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser.ParsedConfirmation;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.OrderConfirmLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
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

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(OrderConfirmLayout.class);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onConfirmClick(@NotNull ContainerActionEvent.Post event) {
        OrderConfirmLayout layout = BazaarLayouts.as(event.getScreenContext(), OrderConfirmLayout.class).orElse(null);
        if (layout == null || !layout.getConfirmSpec().accepts(event.getInteraction())) return;

        TransactionType.Side side = layout.getSide();
        ItemInfo confirmItem = event.toItemInfo().orElse(null);
        if (confirmItem == null) return;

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
