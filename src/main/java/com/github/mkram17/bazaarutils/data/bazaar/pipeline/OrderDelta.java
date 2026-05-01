package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The complete, already-resolved outcome of one source's handling of a single Bazaar
 * interaction — what changed, and how that change should be written, mutated, and
 * announced.
 *
 * <p>Every variant is generic in its {@link BookMutation}'s origin type, but each one
 * describes something confirmed about one order's own state, which in practice means
 * that origin is always a {@link BazaarDataOrigin.UserPositionEvent}. A market read's
 * own book effect has no before/after order pair and fires no {@link UserOrderEvent},
 * so it's applied directly by whichever source produced it rather than wrapped here.
 *
 * <p>{@link #eventsFor} is reused outside this type's own commit paths —
 * {@link FillInference} calls it directly for an inferred fill.
 */
public sealed interface OrderDelta<O extends BazaarDataOrigin> permits
        OrderDelta.Place,
        OrderDelta.Update,
        OrderDelta.Evict,
        OrderDelta.Swap {
    /** The product ID affected by this delta. */
    String productId();

    /**
     * The book mutation this delta carries. Defaults to
     * {@link BookMutation#none()}, so a commit path folding every delta's
     * mutation into one chain never needs to switch on variant type first.
     *
     * <p>This is also where a delta attributes a fill directly to its order: through a
     * {@link BookMutation#filled} decrement naming it, which {@link FillInference} reads
     * back off the {@link BookMutation.MutationOutcome}.
     */
    default @NotNull BookMutation<O> mutation() {
        return BookMutation.none();
    }

    /** The post-transition order to retain in storage assembly. */
    @NotNull Order result();

    /** The atomic {@link UserOrdersStorage.StorageOp} persisting this delta (including slot reindexing when needed). */
    @NotNull UserOrdersStorage.StorageOp toStorageOp();

    /**
     * Builds all {@link UserOrderEvent}s implied by this delta after storage settlement,
     * resolving any reindexed or inferred order state from {@code committedById}.
     */
    default @NotNull List<UserOrderEvent> events(@NotNull Map<UUID, Order> committedById, @NotNull ProfileKey key) {
        return List.of();
    }

    /**
     * Builds {@link UserOrderEvent.Filled} or {@link UserOrderEvent.PartiallyFilled} when
     * {@code placed} already carries fill progress at creation time (e.g. a crossing
     * placement or crossing flip), or {@code null} when still {@link OrderStatus.Set}.
     */
    static @Nullable UserOrderEvent initialFillEvent(@NotNull Order placed, @NotNull ProfileKey key) {
        return switch (placed.status()) {
            case OrderStatus.Filled ignored -> new UserOrderEvent.Filled(placed, key);
            case OrderStatus.Partial ignored -> new UserOrderEvent.PartiallyFilled(placed, placed.filledAmount(), key);
            default -> null;
        };
    }

    /**
     * Derives every {@link UserOrderEvent} implied by a before/after {@link Order}
     * transition, including simultaneous transitions (expiry, fill advance, claim advance).
     */
    static @NotNull List<UserOrderEvent> eventsFor(@NotNull Order before, @NotNull Order after, @NotNull ProfileKey key) {
        var events = new ArrayList<UserOrderEvent>();

        if (after.hasExpired() && !before.hasExpired()) {
            events.add(new UserOrderEvent.Expired(after, key));
        }

        boolean newlyCompleted = after.filledAmount() >= after.originalAmount()
                && before.filledAmount() < before.originalAmount();
        if (newlyCompleted || (after.isFilled() && !before.isFilled())) {
            Order filledSnapshot = after.isFilled() ? after : preClaimFilledSnapshot(before, after);
            events.add(new UserOrderEvent.Filled(filledSnapshot, key));
        } else if (after.filledAmount() > before.filledAmount()) {
            events.add(new UserOrderEvent.PartiallyFilled(after, after.filledAmount() - before.filledAmount(), key));
        }

        if (after.claimedAmount() > before.claimedAmount()) {
            events.add(new UserOrderEvent.Claimed(after, after.claimedAmount() - before.claimedAmount(), key));
        }

        return List.copyOf(events);
    }

    private static @NotNull Order preClaimFilledSnapshot(@NotNull Order before, @NotNull Order after) {
        OrderStatus.FillState filledState = new OrderStatus.Filled(after.lastUpdatedAt());
        OrderStatus filledStatus = before.status() instanceof OrderStatus.Expired(long expiredAt, var ignored)
                ? new OrderStatus.Expired(expiredAt, filledState)
                : filledState;

        return new Order(
                after.id(),
                after.productId(),
                after.side(),
                after.price(),
                after.originalAmount(),
                new OrderProgress(after.progress().filled(), before.progress().claimed(), after.progress().predictedFill()),
                before.slotPosition(),
                filledStatus,
                after.placedAt(),
                after.lastUpdatedAt(),
                after.attribution(),
                after.expiresAt());
    }


    /**
     * New order enters storage. Triggers reindex and {@link UserOrderEvent.Placed}.
     *
     * <p>Attributes nothing: a crossing placement's fill leaves the opposite side's levels,
     * never the level this order rests on, and any tracked makers in the walked levels are
     * inferred normally.
     */
    record Place<O extends BazaarDataOrigin>(@NotNull Order order, @NotNull BookMutation<O> mutation) implements OrderDelta<O> {
        @Override
        public String productId() {
            return order.productId();
        }

        @Override
        public @NotNull Order result() {
            return order;
        }

        @Override
        public @NotNull UserOrdersStorage.StorageOp toStorageOp() {
            return UserOrdersStorage.StorageOp.add(order)
                    .then(UserOrdersStorage.StorageOp.reindexIfOffsets(null, order));
        }

        @Override
        public @NotNull List<UserOrderEvent> events(@NotNull Map<UUID, Order> committedById, @NotNull ProfileKey key) {
            Order resolved = committedById.getOrDefault(order.id(), order);
            var fillEvent = initialFillEvent(resolved, key);

            return fillEvent != null
                    ? List.of(new UserOrderEvent.Placed(resolved, key), fillEvent)
                    : List.of(new UserOrderEvent.Placed(resolved, key));
        }

        /**
         * Builds {@link UserOrderEvent.Filled} or {@link UserOrderEvent.PartiallyFilled}
         * using the post-reindex {@code resolvedOrder}, or {@code null} if unfilled.
         */
        @Nullable
        public UserOrderEvent initialFillEvent(@NotNull Order resolvedOrder, @NotNull ProfileKey key) {
            return OrderDelta.initialFillEvent(resolvedOrder, key);
        }

        /** @see #initialFillEvent(Order, ProfileKey) */
        @Nullable
        public UserOrderEvent initialFillEvent(@NotNull ProfileKey key) {
            return OrderDelta.initialFillEvent(order, key);
        }
    }

    /** Existing tracked order mutated — fill advance, expiry, claim advance, or metadata/slot update. */
    record Update<O extends BazaarDataOrigin>(
            @NotNull Order before,
            @NotNull Order after,
            @NotNull BookMutation<O> mutation
    ) implements OrderDelta<O> {
        @Override
        public String productId() {
            return before.productId();
        }

        @Override
        public @NotNull Order result() {
            return after;
        }

        @Override
        public @NotNull UserOrdersStorage.StorageOp toStorageOp() {
            return UserOrdersStorage.StorageOp.replace(before, ignored -> after)
                    .then(UserOrdersStorage.StorageOp.reindexIfOffsets(before, after));
        }

        /** Constructs an {@link Update} for any before/after order transition and its book mutation. */
        public static <O extends BazaarDataOrigin> @NotNull Update<O> of(@NotNull Order before, @NotNull Order after, @NotNull BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /**
         * Convenience factory for a fill transition. When the fill's volume left a book
         * level, {@code mutation} carries the {@link BookMutation#filled} decrement naming
         * the order, which is what attributes it to that level. An inferred fill carries none.
         */
        public static <O extends BazaarDataOrigin> @NotNull Update<O> fill(@NotNull Order before, @NotNull Order after, @NotNull BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /** Convenience factory for an expiry transition. */
        public static <O extends BazaarDataOrigin> @NotNull Update<O> expiry(@NotNull Order before, @NotNull Order after, @NotNull BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /** Convenience factory for a claim transition with no book mutation. */
        public static <O extends BazaarDataOrigin> @NotNull Update<O> claim(@NotNull Order before, @NotNull Order after) {
            return claim(before, after, BookMutation.none());
        }

        /** Convenience factory for a claim transition that also carries a book mutation (e.g. simultaneous re-price). */
        public static <O extends BazaarDataOrigin> @NotNull Update<O> claim(@NotNull Order before, @NotNull Order after, @NotNull BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /** Builds all {@link UserOrderEvent}s implied by transitioning from {@link #before()} to {@code resolved}. */
        public @NotNull List<UserOrderEvent> events(@NotNull Order resolved, @NotNull ProfileKey key) {
            return eventsFor(before, resolved, key);
        }

        @Override
        public @NotNull List<UserOrderEvent> events(@NotNull Map<UUID, Order> committedById, @NotNull ProfileKey key) {
            return events(committedById.getOrDefault(after.id(), after), key);
        }
    }

    /**
     * Order evicted from storage. {@code before} is its state immediately prior;
     * {@code after} is what actually gets removed and reported in the
     * {@link UserOrderEvent.Cancelled} this fires. {@code mutation} carries whatever
     * book decrement accompanies the removal — {@link BookMutation#none()} when the
     * book side was already cleared by an earlier event.
     */
    record Evict<O extends BazaarDataOrigin>(@NotNull Order before, @NotNull Order after, @NotNull BookMutation<O> mutation) implements OrderDelta<O> {
        @Override
        public String productId() {
            return after.productId();
        }

        @Override
        public @NotNull Order result() {
            return after;
        }

        @Override
        public @NotNull UserOrdersStorage.StorageOp toStorageOp() {
            return UserOrdersStorage.StorageOp.replace(before, ignored -> after)
                    .then(UserOrdersStorage.StorageOp.reindexIfOffsets(before, after));
        }

        /** Builds {@link UserOrderEvent.Claimed} (if claimed amount advanced) and {@link UserOrderEvent.Cancelled}. */
        public @NotNull List<UserOrderEvent> events(@NotNull ProfileKey key) {
            if (after.claimedAmount() > before.claimedAmount()) {
                return List.of(
                        new UserOrderEvent.Claimed(after, after.claimedAmount() - before.claimedAmount(), key),
                        new UserOrderEvent.Cancelled(after, key)
                );
            }

            return List.of(new UserOrderEvent.Cancelled(after, key));
        }

        @Override
        public @NotNull List<UserOrderEvent> events(@NotNull Map<UUID, Order> committedById, @NotNull ProfileKey key) {
            return events(key);
        }
    }

    /**
     * Flip: buy order claimed and new sell offer inserted atomically. The buy book
     * needs no mutation — the buy level was already decremented when the fill was
     * recorded. {@code mutation} places the new sell level (and walks crossed bids
     * if the sell price immediately crosses). Fires {@link UserOrderEvent.Flipped}
     * (plus an initial fill event if the flip immediately crossed).
     */
    record Swap<O extends BazaarDataOrigin>(
            @NotNull Order buyBefore,
            @NotNull Order buyAfter,
            @NotNull Order newSell,
            @NotNull BookMutation<O> mutation
    ) implements OrderDelta<O> {
        @Override
        public String productId() {
            return buyBefore.productId();
        }

        @Override
        public @NotNull Order result() {
            return newSell;
        }

        @Override
        public @NotNull UserOrdersStorage.StorageOp toStorageOp() {
            return UserOrdersStorage.StorageOp.replace(buyBefore, ignored -> buyAfter)
                    .then(UserOrdersStorage.StorageOp.add(newSell))
                    .then(UserOrdersStorage.StorageOp.reindex());
        }

        @Override
        public @NotNull List<UserOrderEvent> events(@NotNull Map<UUID, Order> committedById, @NotNull ProfileKey key) {
            Order resolvedSell = committedById.getOrDefault(newSell.id(), newSell);
            var fillEvent = initialFillEvent(resolvedSell, key);

            return fillEvent != null
                    ? List.of(new UserOrderEvent.Flipped(buyAfter, resolvedSell, key), fillEvent)
                    : List.of(new UserOrderEvent.Flipped(buyAfter, resolvedSell, key));
        }

        @Nullable
        public UserOrderEvent initialFillEvent(@NotNull Order resolvedSell, @NotNull ProfileKey key) {
            return OrderDelta.initialFillEvent(resolvedSell, key);
        }
    }
}
