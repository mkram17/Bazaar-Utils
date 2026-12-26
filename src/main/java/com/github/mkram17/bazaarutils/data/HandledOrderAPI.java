package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Pre-submit position-focus module holding the {@link Order} whose management flow (Options
 * menu or flip-price sign) is currently active.
 *
 * <p>Strictly scoped to {@link #MANAGEMENT_FLOW} on the pre-wire side of the pipeline: set
 * when an Options click is dispatched on {@link BazaarScreenType#ORDERS_PAGE}, preserved across
 * {@link BazaarScreenType#ORDER_OPTIONS} (including all concrete options subtypes) and
 * {@link BazaarScreenType#COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT}, and cleared at
 * {@link Priority#LAST} on {@link ScreenChangeEvent.Post} (including Escape) — strictly after
 * {@link com.github.mkram17.bazaarutils.data.bazaar.requests.OrderFlipCapture} promotes a
 * closing flip sign on {@link ScreenChangeEvent.Pre}.
 */
@Module
public final class HandledOrderAPI extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(HandledOrderAPI.class);

    private static final ScreenMatcher<BazaarScreenType> MANAGEMENT_FLOW = BazaarScreenMatcher.of(
            BazaarScreenType.ORDER_OPTIONS,
            BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);

    private static final AtomicReference<@Nullable Order> FOCUSED = new AtomicReference<>();

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return MANAGEMENT_FLOW;
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.ORDERS_PAGE)
    private void onSlotClick(@NotNull ContainerActionEvent.Post event) {
        if (!OrdersPageLayout.ORDER_GRID.accepts(event.getInteraction())) {
            return;
        }

        int slotIndex = event.getContainerSlot().orElse(-1);
        Order order = RenderedOrdersAPI.get(slotIndex).orElse(null);

        if (order == null) {
            clear();

            return;
        }

        OrdersPageLayout.ClickAction action = OrdersPageLayout.classifyClick(order, event.getInteraction());
        if (action == OrdersPageLayout.ClickAction.OPTIONS) {
            FOCUSED.set(order);

            LOG.debug("Focused order captured for options: {}", order);
        } else {
            LOG.debug("Slot#{} click did not open options (action={} order={})",
                    slotIndex, action, order);
            clear();
        }
    }

    @Subscription(priority = Priority.LAST)
    private void onScreenChange(@NotNull ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            clear();
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        clear();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        clear();
    }

    /** Returns the order whose Options menu is currently focused, if any. */
    public static @NotNull Optional<Order> get() {
        return Optional.ofNullable(FOCUSED.get());
    }

    /** Returns the focused order as an {@link OrderInfo}, if one is focused and its product can still be resolved. */
    public static @NotNull Optional<OrderInfo> getAsInfo() {
        return get().flatMap(OrderInfo::of);
    }

    private static void clear() {
        Order value = FOCUSED.getAndSet(null);
        if (value != null) LOG.debug("Focused order cleared: {}", value);
    }
}
