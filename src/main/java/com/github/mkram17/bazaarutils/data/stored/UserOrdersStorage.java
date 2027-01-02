package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.github.mkram17.bazaarutils.utils.storage.profile.PagedProfileStorage;
import com.google.common.collect.ImmutableList;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Per-profile persistent storage for the player's tracked Bazaar orders.
 *
 * <p>Every write goes through {@link #apply}: it runs a {@link StorageOp} against a
 * mutable working copy of the current immutable list, strips terminal orders (cancelled or
 * claimed), and commits an {@link ImmutableList} via {@link PagedProfileStorage#replaceIfChanged}.
 */
@NullMarked
public final class UserOrdersStorage {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(UserOrdersStorage.class);
    private static final GenerationKeyed.Counter GENERATION = GenerationKeyed.counter();

    private UserOrdersStorage() {}

    /** Schema version 0; eager-loaded, resident, quarantine corrupted files. */
    private static final PagedProfileStorage<ImmutableList<Order>> STORAGE = new PagedProfileStorage<>(
            0,
            "user_orders",
            ImmutableList::of,
            ignoredVersion -> Order.CODEC.listOf().xmap(ImmutableList::copyOf, List::copyOf),
            StoragePolicy.DEFAULT
    );

    /** Monotonically advanced generation token on every {@link #apply} commit. */
    public static GenerationKeyed.Token generation() {
        return GENERATION.getGeneration();
    }

    /** Monotonically incremented on every {@link #apply} commit. */
    public static long version() {
        return GENERATION.getGeneration().id();
    }

    /** Returns an immutable snapshot of every stored order for this profile (wait-free, zero-copy). */
    public static List<Order> orders(ProfileKey key) {
        return STORAGE.get(key.toIdentity());
    }

    /** Returns this profile's active (non-terminal) orders. */
    public static List<Order> active(ProfileKey key) {
        return orders(key).stream().filter(Order::isActionable).toList();
    }

    /** Every (player, profile) pair with a stored or touched entry — not filtered to the current player. */
    public static Set<ProfileKey> knownProfiles() {
        return STORAGE.knownKeys().stream().map(ProfileKey::of).collect(Collectors.toUnmodifiableSet());
    }

    /** Every stored profile's immutable order snapshot, keyed by {@link ProfileKey}. */
    public static Map<ProfileKey, List<Order>> allKnown() {
        Map<ProfileKey, List<Order>> result = new LinkedHashMap<>();

        STORAGE.allKnown().forEach((identity, orders) -> result.put(ProfileKey.of(identity), orders));

        return Collections.unmodifiableMap(result);
    }

    /**
     * Applies {@code operation} to {@code key}'s stored order list, strips terminal
     * orders (cancelled or claimed) from the result, stages an async write if changed,
     * and returns the immutable post-commit snapshot.
     */
    public static List<Order> apply(ProfileKey key, StorageOp operation) {
        var identity = key.toIdentity();
        var result = new AtomicReference<ImmutableList<Order>>(ImmutableList.of());

        STORAGE.replaceIfChanged(identity, current -> {
            var transformed = operation.apply(new ArrayList<>(current));
            var filtered = transformed.stream()
                    .filter(Order::isActionable)
                    .collect(ImmutableList.toImmutableList());

            LOG.debug("Persist[{}]: {} → {} orders (dropped {} terminal)",
                    key, transformed.size(), filtered.size(), transformed.size() - filtered.size());

            result.set(filtered);

            return filtered;
        });

        GENERATION.bump();
        return result.get();
    }

    /** Returns the order with matching {@code id} in {@code list}. */
    public static Optional<Order> findById(List<Order> list, UUID id) {
        return list.stream().filter(order -> order.id().equals(id)).findFirst();
    }

    /**
     * Composable transformation over a mutable order list. Chain with {@link #then};
     * commit atomically via {@link UserOrdersStorage#apply}. Implementations must not
     * assume the list is sorted or deduplicated.
     */
    @FunctionalInterface
    public interface StorageOp extends UnaryOperator<List<Order>> {

        /** Sequences {@code this} then {@code next}, like {@link Function#andThen}. */
        default StorageOp then(StorageOp next) {
            return list -> next.apply(this.apply(list));
        }

        /** Replaces the live entry matching {@code target}'s id with its cancelled copy. */
        static StorageOp cancel(Order target, BazaarDataOrigin origin) {
            return list -> list.stream()
                    .map(order -> order.id().equals(target.id()) && order.isActionable()
                            ? order.cancelled(origin)
                            : order)
                    .collect(Collectors.toCollection(ArrayList::new));
        }

        /** Replaces the order matching {@code target}'s id with {@code mutation.apply(order)}. */
        static StorageOp replace(Order target, UnaryOperator<Order> mutation) {
            return list -> list.stream()
                    .map(order -> order.id().equals(target.id()) ? mutation.apply(order) : order)
                    .collect(Collectors.toCollection(ArrayList::new));
        }

        /** Appends {@code order} to the list. */
        static StorageOp add(Order order) {
            return list -> {
                var next = new ArrayList<>(list);
                next.add(order);

                return next;
            };
        }

        /** Full reindex — unconditional. */
        static StorageOp reindex() {
            return OrdersPageGrid::reindexActive;
        }

        /**
         * Reindexes every active order when a state change alters layout positioning.
         *
         * <p>A layout shift occurs when an order transitions to/from an actionable state,
         * when its filled status changes, or if its price changes.
         *
         * <p>Note: A shift does not just affect the immediate product group. For example,
         * if a SELL order becomes terminal, it might reduce the total number of SELL rows
         * on the screen, shifting ALL subsequent BUY orders up by an entire row (7 slots).
         *
         * @param before the order's state immediately prior to this update
         * @param after  the order's state this update produces
         * @return a {@link StorageOp} that applies the reindex if necessary
         */
        static StorageOp reindexIfOffsets(@Nullable Order before, @Nullable Order after) {
            if (before == null || after == null) {
                return OrdersPageGrid::reindexActive;
            }

            boolean actionableChanged = before.isActionable() != after.isActionable();
            boolean filledChanged = before.isFilled() != after.isFilled();
            boolean priceChanged = before.hasKnownPrice() != after.hasKnownPrice()
                    || (before.hasKnownPrice() && Double.compare(before.pricePerItem(), after.pricePerItem()) != 0);

            if (actionableChanged || filledChanged || priceChanged) {
                return OrdersPageGrid::reindexActive;
            }

            return list -> list;
        }
    }
}
