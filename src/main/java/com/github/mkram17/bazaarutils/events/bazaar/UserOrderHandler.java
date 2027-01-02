package com.github.mkram17.bazaarutils.events.bazaar;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.data.BazaarDataUpdateEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.github.mkram17.bazaarutils.BazaarUtils.EVENT_BUS;

/**
 * Tracks per-order {@link PricingPosition.PositionContext} and fires {@link UserOrderPositionEvent} on
 * transitions.
 *
 * <p>Reacts to book updates and direct {@link UserOrderEvent} lifecycle transitions so no position
 * change or pruning is missed regardless of whether a transition mutated the book. Since a book
 * update carries no notion of which profile is "active," every book check runs across every known
 * profile's own orders, not just whichever one happens to be played.
 */
@NullMarked
@BazaarUtilsModule
public final class UserOrderHandler {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(UserOrderHandler.class);

    /** Last-known position per open order, per profile — the baseline every new reading is compared against. */
    private final Map<ProfileKey, Map<UUID, PricingPosition.PositionContext>> lastKnown = new HashMap<>();

    @Subscription(priority = Priority.HIGHEST)
    private void onDataUpdate(BazaarDataUpdateEvent event) {
        if (!event.getBookChangedProducts().isEmpty()) {
            checkAllProfiles(event.getBookChangedProducts());
        }
    }

    @Subscription(priority = Priority.HIGHEST)
    private void onOrderEvent(UserOrderEvent event) {
        ProfileKey key = event.getProfileKey();
        List<Order> storage = UserOrdersStorage.orders(key);

        checkPositions(key, storage, Set.of(event.getOrder().productId()));
    }

    /** Runs {@link #checkPositions} against every profile {@link UserOrdersStorage} currently knows about. */
    private void checkAllProfiles(Set<String> changeset) {
        UserOrdersStorage.allKnown().forEach((key, storage) -> checkPositions(key, storage, changeset));
    }

    /**
     * Checks every open order in {@code storage} whose product is in {@code changeset},
     * then prunes {@code lastKnown}'s entries for this profile down to orders still open —
     * removing empty profile maps so stale/idle profiles don't accumulate empty buckets.
     */
    private void checkPositions(ProfileKey key, List<Order> storage, Set<String> changeset) {
        List<Order> affected = storage.stream()
                .filter(Order::isOpen)
                .filter(order -> changeset.contains(order.productId()))
                .toList();

        var known = lastKnown.get(key);
        if (affected.isEmpty() && known == null) return;

        if (known == null) {
            known = new HashMap<>();
            lastKnown.put(key, known);
        }

        for (Order order : affected) {
            checkOrder(key, order, storage, known);
        }

        Set<UUID> openIds = storage.stream()
                .filter(Order::isOpen)
                .map(Order::id)
                .collect(Collectors.toSet());
        known.keySet().retainAll(openIds);

        if (known.isEmpty()) {
            lastKnown.remove(key);
        }
    }

    /**
     * Computes the order's current {@link PricingPosition.PositionContext} and fires
     * {@link UserOrderPositionEvent} if it differs from the last known value for this
     * profile.
     */
    private void checkOrder(ProfileKey key, Order order, List<Order> userOrders, Map<UUID, PricingPosition.PositionContext> known) {
        var current = order.positionContext(userOrders).orElse(null);
        if (current == null) {
            LOG.warnOnce("missing-market-data:" + order.productId(), "{} — no market data, position check skipped", order);

            return;
        }

        var previous = known.put(order.id(), current);
        if (Objects.equals(current, previous)) {
            LOG.trace("[{}] {} — position unchanged ({})", key.profileName(), order, current);

            return;
        }

        PricingPosition previousClass = previous != null ? previous.classify(false) : null;
        PricingPosition currentClass = current.classify(false);
        if (previous == null) {
            LOG.info("[{}] {} — initial {} ({})", key.profileName(), order, currentClass, current);
        } else if (previousClass != currentClass) {
            LOG.info("[{}] {} — standing {} → {} ({} → {})",
                    key.profileName(), order, previousClass, currentClass, previous, current);
        } else {
            LOG.debug("[{}] {} — context {} ({} → {})",
                    key.profileName(), order, currentClass, previous, current);
        }

        new UserOrderPositionEvent(key, order, current, previous).post(EVENT_BUS);
    }
}
