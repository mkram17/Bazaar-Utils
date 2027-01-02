package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.Optional;
import java.util.UUID;

/**
 * Pre-submit position-focus module tracking the {@link Order} whose management flow (Options
 * menu or flip-price sign) is currently active.
 *
 * <p>Stores the focused order's {@link UUID} and {@link ProfileKey} alongside the capture-time
 * snapshot so {@link #get()} resolves the live {@link Order} from {@link UserOrdersStorage}
 * whenever present, avoiding stale state if a background fill occurs while the Options menu is open.
 *
 * <p>Strictly scoped to {@link #MANAGEMENT_FLOW} on the pre-wire side of the pipeline: set
 * when an Options click is dispatched on {@link BazaarScreenType#ORDERS_PAGE}, preserved across
 * {@link BazaarScreenType#ORDER_OPTIONS} (including all concrete options subtypes) and
 * {@link BazaarScreenType#COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT}, and cleared at
 * {@link Priority#LAST} on {@link ScreenChangeEvent.Post} (including Escape) — strictly after
 * {@link com.github.mkram17.bazaarutils.data.bazaar.requests.OrderFlipCapture} promotes a
 * closing flip sign on {@link ScreenChangeEvent.Pre}.
 */
@NullMarked
@BazaarUtilsModule(priority = Priority.HIGH)
public final class HandledOrderAPI implements ScreenConstrained {

    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(HandledOrderAPI.class);

    private static final ScreenMatcher<BazaarScreenType> MANAGEMENT_FLOW = BazaarScreenMatcher.of(
            BazaarScreenType.ORDER_OPTIONS,
            BazaarScreenType.COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT);

    private static final GenerationKeyed.Counter GENERATION = GenerationKeyed.counter();
    private static volatile @Nullable FocusedOrder focused;

    /** Pull-only generation advancing whenever the focused order changes or clears. */
    public static Generation generation() {
        return Generation.of(GENERATION);
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return MANAGEMENT_FLOW;
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(BazaarScreenType.ORDERS_PAGE)
    private void onSlotClick(ContainerActionEvent.Post event) {
        if (!OrdersPageLayout.ORDER_GRID.accepts(event.getInteraction())) {
            return;
        }

        int slotIndex = event.getContainerSlot().orElse(-1);
        Order order = RenderedOrdersAPI.get(slotIndex);
        if (order == null) {
            clear();

            return;
        }

        OrdersPageLayout.ClickAction action = OrdersPageLayout.classifyClick(order, event.getInteraction());
        if (action == OrdersPageLayout.ClickAction.OPTIONS) {
            ProfileKey key = RenderedOrdersAPI.key().orElseGet(() -> ProfileKey.current().orElse(null));
            focused = new FocusedOrder(key, order.id(), order);
            GENERATION.bump();

            LOG.debug("Focused order captured for options: {}", order);
        } else {
            LOG.debug("Slot#{} click did not open options (action={} order={})",
                    slotIndex, action, order);
            clear();
        }
    }

    @Subscription(priority = Priority.LAST)
    private void onScreenChange(ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            clear();
        }
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(ProfileChangeEvent ignored) {
        clear();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent ignored) {
        clear();
    }

    /** Returns the live order whose Options menu is currently focused, if any. */
    public static Optional<Order> get() {
        FocusedOrder current = focused;
        if (current == null) return Optional.empty();

        if (current.key() != null) {
            Optional<Order> live = Order.findById(UserOrdersStorage.orders(current.key()), current.orderId());
            if (live.isPresent()) return live;
        }

        return Optional.of(current.fallback());
    }

    /** Returns the focused order as an {@link OrderInfo}, if one is focused and its product can still be resolved. */
    public static Optional<OrderInfo> getAsInfo() {
        return get().flatMap(OrderInfo::of);
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    public static final DebugDumpTopic TOPIC =
            DebugDumpTopic.of("screen/staged", "Screen: Staged", false);

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry.live(TOPIC, dump -> {
        Optional<Order> focused = get();
        Optional<TransactionConfirmationParser.ParsedConfirmation.Submitted> confirm = TransactionAPI.get();
        dump.field("focused", focused.map(Order::describe).orElse("none"))
                .field("confirm", confirm.map(TransactionConfirmationParser.ParsedConfirmation::describe).orElse("none"));
    });

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static void clear() {
        FocusedOrder value = focused;
        if (value != null) {
            focused = null;
            GENERATION.bump();
            LOG.debug("Focused order cleared: {}", value.fallback());
        }
    }

    private record FocusedOrder(@Nullable ProfileKey key, UUID orderId, Order fallback) {}
}
