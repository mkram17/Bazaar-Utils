package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * O(1) slot → order view of the Bazaar Orders page.
 *
 * <p>While the Orders page is open, {@link #update} seals a {@link State.FrozenPage} so background
 * fills, expiries, and co-op changes never mutate the rendered slot state. Leaving the Orders
 * page or switching profiles clears the frozen page, falling back to a lazy cached projection
 * of {@link UserOrdersStorage}.
 */
@Module
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final State STATE = new State();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static @NotNull Optional<Order> get(int slot) {
        return STATE.get(slot);
    }

    /** Returns the unmodifiable slot → order map for the open Orders page, or the live projected layout while closed. */
    public static @NotNull Map<Integer, Order> bySlot() {
        return STATE.bySlot();
    }

    /** Flat list of orders that fed the current slot map. Empty when no profile is active. */
    public static @NotNull List<Order> orders() {
        return STATE.orders();
    }

    /** The profile key the current view belongs to. */
    public static @NotNull Optional<ProfileKey> key() {
        return STATE.key();
    }

    /** Returns {@code true} while a sealed Orders page snapshot is active. */
    public static boolean isOpen() {
        return STATE.isOpen();
    }

    /** Bumped atomically every time the active slot → order mapping changes. */
    public static long generation() {
        return STATE.generation();
    }

    /** Seals the confirmed per-slot layout from one Orders page reconciliation. */
    public static void update(@NotNull Map<Integer, Order> onScreenBySlot, @NotNull List<Order> orders, @NotNull ProfileKey key) {
        STATE.update(onScreenBySlot, orders, key);
    }

    /**
     * Projects a confirmed terminal order removal (e.g. a filled claim reconciled from chat)
     * onto the frozen open snapshot without reading {@link UserOrdersStorage}. Remaining frozen
     * {@link Order} objects stay insulated from background mutations while shifting forward to
     * match Hypixel's post-claim menu layout until the refreshed screen's {@link #update} arrives.
     */
    public static void projectRemoval(@NotNull ProfileKey key, @NotNull UUID orderId) {
        STATE.projectRemoval(key, orderId);
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    private void onScreenChange(@NotNull ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            STATE.clearFrozen();
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        STATE.clearAll();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        STATE.clearAll();
    }

    // ── Internal State & Indexing ─────────────────────────────────────────────

    /** Instantiable state backing {@link RenderedOrdersAPI}. */
    public static final class State {
        private final AtomicLong generation = new AtomicLong();
        private final AtomicReference<@Nullable FrozenPage> frozen = new AtomicReference<>();
        private final AtomicReference<@Nullable LiveView> liveCache = new AtomicReference<>();

        public @NotNull Optional<Order> get(int slot) {
            return Optional.ofNullable(bySlot().get(slot));
        }

        public @NotNull Map<Integer, Order> bySlot() {
            FrozenPage page = frozen.get();
            if (page != null) return page.bySlot();

            LiveView live = liveView();
            return live != null ? live.bySlot() : Map.of();
        }

        public @NotNull List<Order> orders() {
            FrozenPage page = frozen.get();
            if (page != null) return page.orders();

            LiveView live = liveView();
            return live != null ? live.orders() : List.of();
        }

        public @NotNull Optional<ProfileKey> key() {
            FrozenPage page = frozen.get();
            if (page != null) return Optional.of(page.key());

            LiveView live = liveView();
            return live != null ? Optional.of(live.key()) : Optional.empty();
        }

        public boolean isOpen() {
            return frozen.get() != null;
        }

        public long generation() {
            FrozenPage page = frozen.get();
            if (page != null) return page.generation();

            LiveView live = liveView();
            return live != null ? live.generation() : 0L;
        }

        public void update(@NotNull Map<Integer, Order> onScreenBySlot, @NotNull List<Order> orders, @NotNull ProfileKey key) {
            Map<Integer, Order> slotCopy = Map.copyOf(onScreenBySlot);
            List<Order> orderCopy = List.copyOf(orders);

            frozen.set(new FrozenPage(generation.incrementAndGet(), slotCopy, orderCopy, key));

            Util.logMessage("RenderedOrdersAPI: %d slots confirmed".formatted(slotCopy.size()));
        }

        public void projectRemoval(@NotNull ProfileKey key, @NotNull UUID orderId) {
            frozen.updateAndGet(page -> page != null && key.equals(page.key())
                    ? withoutOrder(page, orderId)
                    : page);
        }

        public void clearFrozen() {
            frozen.set(null);
        }

        public void clearAll() {
            frozen.set(null);
            liveCache.set(null);
        }

        private @NotNull FrozenPage withoutOrder(@NotNull FrozenPage page, @NotNull UUID orderId) {
            List<Order> remaining = page.orders().stream()
                    .filter(order -> !order.id().equals(orderId))
                    .toList();
            if (remaining.size() == page.orders().size()) return page;

            List<Order> reindexed = List.copyOf(OrdersPageLayout.reindexActive(remaining));
            return new FrozenPage(generation.incrementAndGet(), indexVisible(reindexed), reindexed, page.key());
        }

        private @Nullable LiveView liveView() {
            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) return null;

            long storageVersion = UserOrdersStorage.version();
            LiveView cached = liveCache.get();
            if (cached != null && cached.storageVersion() == storageVersion && key.equals(cached.key())) {
                return cached;
            }

            List<Order> orders = UserOrdersStorage.active(key);
            LiveView next = new LiveView(generation.incrementAndGet(), storageVersion, key, indexVisible(orders), orders);
            liveCache.compareAndSet(cached, next);
            return next;
        }

        private static @NotNull Map<Integer, Order> indexVisible(@NotNull List<Order> orders) {
            return orders.stream()
                    .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                    .collect(Collectors.toUnmodifiableMap(
                            order -> order.slotPosition().indexIfVisible().getAsInt(),
                            order -> order,
                            (existing, replacement) -> replacement
                    ));
        }

        private record FrozenPage(
                long generation,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders,
                @NotNull ProfileKey key
        ) {}

        private record LiveView(
                long generation,
                long storageVersion,
                @NotNull ProfileKey key,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders
        ) {}
    }
}
