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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * O(1) slot → order view of the Bazaar Orders page.
 *
 * <p>While the Orders page is open, {@link #update} seals a {@link FrozenPage} so background
 * fills, expiries, and co-op changes never mutate the rendered slot state. Leaving the Orders
 * page or switching profiles clears the frozen page, falling back to a lazy cached projection
 * of {@link UserOrdersStorage}.
 */
@Module
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);

    private static final AtomicLong GENERATION = new AtomicLong();
    private static final AtomicReference<@Nullable FrozenPage> FROZEN = new AtomicReference<>();
    private static final AtomicReference<@Nullable LiveView> LIVE_CACHE = new AtomicReference<>();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static @NotNull Optional<Order> get(int slot) {
        return Optional.ofNullable(bySlot().get(slot));
    }

    /** Returns the unmodifiable slot → order map for the open Orders page, or the live projected layout while closed. */
    public static @NotNull Map<Integer, Order> bySlot() {
        FrozenPage frozen = FROZEN.get();
        if (frozen != null) return frozen.bySlot();

        LiveView live = liveView();
        return live != null ? live.bySlot() : Map.of();
    }

    /** Flat list of orders that fed the current slot map. Empty when no profile is active. */
    public static @NotNull List<Order> orders() {
        FrozenPage frozen = FROZEN.get();
        if (frozen != null) return frozen.orders();

        LiveView live = liveView();
        return live != null ? live.orders() : List.of();
    }

    /** The profile key the current view belongs to. */
    public static @NotNull Optional<ProfileKey> key() {
        FrozenPage frozen = FROZEN.get();
        if (frozen != null) return Optional.of(frozen.key());

        LiveView live = liveView();
        return live != null ? Optional.of(live.key()) : Optional.empty();
    }

    /** Returns {@code true} while a sealed Orders page snapshot is active. */
    public static boolean isOpen() {
        return FROZEN.get() != null;
    }

    /** Bumped atomically every time the active slot → order mapping changes. */
    public static long generation() {
        FrozenPage frozen = FROZEN.get();
        if (frozen != null) return frozen.generation();

        LiveView live = liveView();
        return live != null ? live.generation() : 0L;
    }

    /** Seals the confirmed per-slot layout from one Orders page reconciliation. */
    public static void update(@NotNull Map<Integer, Order> onScreenBySlot, @NotNull List<Order> orders, @NotNull ProfileKey key) {
        Map<Integer, Order> slotCopy = Map.copyOf(onScreenBySlot);
        List<Order> orderCopy = List.copyOf(orders);

        FROZEN.set(new FrozenPage(GENERATION.incrementAndGet(), slotCopy, orderCopy, key));

        Util.logMessage("RenderedOrdersAPI: %d slots confirmed".formatted(slotCopy.size()));
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    private void onScreenChange(@NotNull ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            FROZEN.set(null);
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        FROZEN.set(null);
        LIVE_CACHE.set(null);
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        FROZEN.set(null);
        LIVE_CACHE.set(null);
    }

    // ── Internal State & Indexing ─────────────────────────────────────────────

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

    private static @Nullable LiveView liveView() {
        ProfileKey key = ProfileKey.current().orElse(null);
        if (key == null) return null;

        long storageVersion = UserOrdersStorage.version();
        LiveView cached = LIVE_CACHE.get();
        if (cached != null && cached.storageVersion() == storageVersion && key.equals(cached.key())) {
            return cached;
        }

        List<Order> orders = UserOrdersStorage.active(key);
        LiveView next = new LiveView(GENERATION.incrementAndGet(), storageVersion, key, indexVisible(orders), orders);
        LIVE_CACHE.compareAndSet(cached, next);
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
}
