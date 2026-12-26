package com.github.mkram17.bazaarutils.data.bazaar.requests;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.RenderedOrdersAPI;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.bazaar.chat.order.OrderRejectionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.PageOrderParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.SlotLookup;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;

import java.util.OptionalInt;
import java.util.UUID;

/**
 * Wire-crossing promoter for {@link OrderRequest.Claim}: claims have no intermediate staging
 * screen, so this promotes one or more orders directly from {@link RenderedOrdersAPI} or
 * {@link UserOrdersStorage} into the {@link OrderRequestAPI} outbox (bounding physical buy
 * claims by free inventory capacity) and aborts on venue rejection.
 */
@Module
public final class OrderClaimCapture extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(OrderClaimCapture.class);

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onOrderClick(@NotNull SlotInteractionEvent event) {
        if (!event.isContainerClick() || event.getSlot().getItem().isEmpty()) return;

        Order order = RenderedOrdersAPI.get(event.getSlot().getContainerSlot()).orElse(null);
        if (order == null) return;

        boolean sackClaimable = event.isShiftLeftClick()
                && PageOrderParser.isSackClaimable(event.getSlot().getItem());
        OrdersPageLayout.ClickAction action = OrdersPageLayout.classifyClick(order, event, sackClaimable);
        if (action == null) return;

        OrderRequest.Claim claim = buildClaim(order, action, event);
        if (claim == null) return;

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return;

        OrderRequestAPI.submit(key, claim);
    }

    private static @Nullable OrderRequest.Claim buildClaim(
            @NotNull Order order,
            @NotNull OrdersPageLayout.ClickAction action,
            @NotNull SlotInteractionEvent event) {
        return switch (action) {
            case OPTIONS -> null;
            case CLAIM_TO_SACKS -> new OrderRequest.Claim(
                    UUID.randomUUID(), System.currentTimeMillis(),
                    order, OptionalInt.empty(), OrderRequest.ClaimDestination.SACKS, null);
            case CLAIM -> {
                if (order.isSellOffer() || order.productId().startsWith("ESSENCE_")) {
                    yield new OrderRequest.Claim(
                            UUID.randomUUID(), System.currentTimeMillis(),
                            order, OptionalInt.of(order.unclaimedFilled()));
                }

                var player = Minecraft.getInstance().player;
                if (player == null) yield null;

                int free = SlotLookup.remainingInventoryCapacity(
                        player.getInventory(),
                        event.getSlot().getItem(),
                        order.productId());
                if (free <= 0) {
                    LOG.debug("Claim click captured with full inventory (no-inventory-space): {}", order);
                    yield new OrderRequest.Claim(
                            UUID.randomUUID(), System.currentTimeMillis(),
                            order, OptionalInt.of(0), OrderRequest.ClaimDestination.INVENTORY,
                            OrderRequest.ClaimHint.NO_INVENTORY_SPACE);
                }

                yield new OrderRequest.Claim(
                        UUID.randomUUID(), System.currentTimeMillis(),
                        order, OptionalInt.of(Math.min(order.unclaimedFilled(), free)));
            }
        };
    }

    @Subscription(priority = Priority.LOW)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onClaimAllCoinsClick(@NotNull SlotInteractionEvent event) {
        if (!event.isContainerClick()) return;

        ScreenContext context = ScreenManager.getInstance().current().orElse(null);
        if (context == null) return;

        ItemInfo hopper = OrdersPageLayout.getClaimAllCoinsItem(context).orElse(null);
        if (hopper == null || hopper.slotIndex() != event.getSlot().getContainerSlot()) return;

        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return;

        long now = System.currentTimeMillis();
        UserOrdersStorage.active(key).stream()
                .filter(Order::isSellOffer)
                .filter(Order::hasUnclaimedFill)
                .sorted(OrdersPageLayout.BY_DISPLAY_ORDER)
                .forEach(order -> OrderRequestAPI.submit(
                        key,
                        new OrderRequest.Claim(UUID.randomUUID(), now, order, OptionalInt.of(order.unclaimedFilled()))));
    }

    @Subscription
    @OnlyOnSkyBlock
    private void onClaimRejected(@NotNull OrderRejectionEvent.Claim event) {
        ProfileKey.current()
                .ifPresent(key -> OrderRequestAPI.abort(key, OrderRequest.Claim.class, event.message));
    }
}
