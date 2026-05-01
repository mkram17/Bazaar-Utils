package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderQuantity;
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
        OrderDelta.BookOnly,
        OrderDelta.Place,
        OrderDelta.Update,
        OrderDelta.Evict,
        OrderDelta.Swap {
    /**
     * The book mutation this delta carries. Defaults to
     * {@link BookMutation#none()}, so a commit path folding every delta's
     * mutation into one chain never needs to switch on variant type first.
     *
     * <p>This is also where a delta attributes a fill directly to its order: through a
     * {@link BookMutation#filled} decrement naming it, which {@link FillInference} reads
     * back off the {@link BookMutation.MutationOutcome}.
     */
    default BookMutation<O> mutation() {
        return BookMutation.none();
    }

    /** The post-transition order to retain in storage assembly, or {@code null} for book-only deltas. */
    default @Nullable Order result() {
        return null;
    }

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

        if (after.isFilled() && !before.isFilled()) {
            events.add(new UserOrderEvent.Filled(after, key));
        } else if (after.filledAmount() > before.filledAmount()) {
            events.add(new UserOrderEvent.PartiallyFilled(after, after.filledAmount() - before.filledAmount(), key));
        }

        if (after.claimedAmount() > before.claimedAmount()) {
            events.add(new UserOrderEvent.Claimed(after, after.claimedAmount() - before.claimedAmount(), key));
        }

        return List.copyOf(events);
    }

    /**
     * Reconciles the book decrement for transitioning {@code before -> after} when {@code before}
     * carried truncated fill bounds and settles to exact or exits the price level. Falls back to
     * {@code nominalVolume} whenever the live level is missing, shares the level with external orders
     * under {@link PriceLevel.Basis#VOLUME_AND_COUNT}, or implies a pre-transition balance outside
     * {@code before.unfilled()}'s trust band.
     */
    static int bookDecrement(
            @NotNull Order before,
            @NotNull Order after,
            int nominalVolume,
            @NotNull List<Order> orders) {
        if (!before.isOpen() || !before.hasKnownPrice() || before.unfilled().isExact()) {
            return nominalVolume;
        }

        PriceLevel<?> liveLevel = queryLevel(before).orElse(null);
        PriceLevel.Occupancy remainingOwn = remainingOccupancyAt(before, after, orders);
        return bookDecrement(before, after, nominalVolume, liveLevel, remainingOwn, 0L, 0);
    }

    /** Pure single-transition form of {@link #bookDecrement(Order, Order, int, List)} for a pre-fetched {@code liveLevel}. */
    static int bookDecrement(
            @NotNull Order before,
            @NotNull Order after,
            int nominalVolume,
            @Nullable PriceLevel<?> liveLevel,
            @NotNull PriceLevel.Occupancy remainingOwn) {
        return bookDecrement(before, after, nominalVolume, liveLevel, remainingOwn, 0L, 0);
    }

    private static int bookDecrement(
            @NotNull Order before,
            @NotNull Order after,
            int nominalVolume,
            @Nullable PriceLevel<?> liveLevel,
            @NotNull PriceLevel.Occupancy remainingOwn,
            long siblingVolumeOffset,
            int siblingCountOffset) {
        if (liveLevel == null || !before.isOpen() || before.unfilled().isExact()) {
            return nominalVolume;
        }

        boolean stillOnLevel = staysOnSameLevel(before, after);
        if (stillOnLevel && after.unfilled().isTruncated()) {
            return nominalVolume;
        }

        int evicted = stillOnLevel ? 0 : 1;
        if (liveLevel.orderCount() + siblingCountOffset - evicted > remainingOwn.orderCount()) {
            return nominalVolume;
        }

        long bookDelta = (liveLevel.totalVolume() + siblingVolumeOffset) - remainingOwn.totalVolume();
        if (bookDelta < 0L || bookDelta > Integer.MAX_VALUE) {
            return nominalVolume;
        }

        int afterUnfilled = stillOnLevel ? Math.max(0, after.unfilledAmount()) : 0;
        long impliedBefore = bookDelta + afterUnfilled;
        OrderQuantity beforeUnfilled = before.unfilled();
        if (impliedBefore > Integer.MAX_VALUE || !beforeUnfilled.contains((int) impliedBefore)) {
            return nominalVolume;
        }

        return (int) bookDelta;
    }

    /**
     * Reconciles per-{@link PriceGroup} book decrements across a batch of screen {@code deltas} once
     * the post-transition open order list ({@code openAfter}) is known.
     */
    static <O extends BazaarDataOrigin.UserPositionEvent> List<OrderDelta<O>> reconcileWithBook(
            @NotNull List<OrderDelta<O>> deltas,
            @NotNull List<Order> openAfter) {
        boolean anyCandidate = deltas.stream().anyMatch(OrderDelta::canReconcileTruncation);
        if (!anyCandidate) return deltas;

        var adjusted = new ArrayList<OrderDelta<O>>(deltas);
        var groupOffsets = new long[adjusted.size()];
        var countOffsets = new int[adjusted.size()];
        var groups = new PriceGroup[adjusted.size()];
        for (int i = 0; i < adjusted.size(); i++) {
            OrderDelta<O> delta = adjusted.get(i);
            PriceGroup group = touchedGroup(delta);
            groups[i] = group;
            if (group != null) {
                groupOffsets[i] = signedBookOffset(delta, group);
                countOffsets[i] = signedCountOffset(delta, group);
            }
        }

        for (int i = 0; i < adjusted.size(); i++) {
            OrderDelta<O> current = adjusted.get(i);
            if (!canReconcileTruncation(current)) continue;

            Order before = beforeOf(current);
            Order after = current.result();
            PriceGroup group = groups[i];
            if (before == null || after == null || group == null) continue;

            PriceLevel<?> liveLevel = BazaarDataQuery.product(before.productId())
                    .flatMap(book -> book.side(group.type()).at(group.price()))
                    .orElse(null);
            if (liveLevel == null) continue;

            long siblingVolumeOffset = 0L;
            int siblingCountOffset = 0;
            for (int j = 0; j < adjusted.size(); j++) {
                if (j != i && group.equals(groups[j])) {
                    siblingVolumeOffset += groupOffsets[j];
                    siblingCountOffset += countOffsets[j];
                }
            }

            PriceLevel.Occupancy remainingOwn = remainingOccupancyAt(before, after, openAfter);
            OrderDelta<O> next = reconcileOne(current, before, after, liveLevel, remainingOwn, siblingVolumeOffset, siblingCountOffset);
            if (next != current) {
                adjusted.set(i, next);
                groupOffsets[i] = signedBookOffset(next, group);
            }
        }

        return List.copyOf(adjusted);
    }

    private static boolean canReconcileTruncation(@NotNull OrderDelta<?> delta) {
        Order before = beforeOf(delta);
        Order after = delta.result();
        if (before == null || after == null || !before.isOpen() || !before.hasKnownPrice() || before.unfilled().isExact()) {
            return false;
        }
        return !staysOnSameLevel(before, after)
                || (!before.fill().equals(after.fill()) && after.unfilled().isExact());
    }

    private static @Nullable Order beforeOf(@NotNull OrderDelta<?> delta) {
        return switch (delta) {
            case Update<?> u -> u.before();
            case Evict<?> e -> e.before();
            default -> null;
        };
    }

    private static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta<O> reconcileOne(
            OrderDelta<O> current,
            Order before,
            Order after,
            PriceLevel<?> liveLevel,
            PriceLevel.Occupancy remainingOwn,
            long siblingVolumeOffset,
            int siblingCountOffset) {
        var transaction = TransactionType.of(before.side(), TransactionType.Method.ORDER);
        if (current instanceof Evict<O> evict) {
            int nominal = before.unfilledAmount();
            int bookWithdrawn = bookDecrement(before, after, nominal, liveLevel, remainingOwn, siblingVolumeOffset, siblingCountOffset);
            if (bookWithdrawn == nominal || (bookWithdrawn <= 0 && evict.mutation() instanceof BookMutation.None)) {
                return evict;
            }
            BookMutation<O> mutation = bookWithdrawn > 0
                    ? BookMutation.withdrawn(transaction, before.pricePerItem(), bookWithdrawn)
                    : BookMutation.none();
            return new Evict<>(before, after, mutation);
        }

        if (!(current instanceof Update<O> update)) return current;

        if (!staysOnSameLevel(before, after) && !after.hasExpired()) {
            int nominal = before.unfilledAmount();
            int bookWithdrawn = bookDecrement(before, after, nominal, liveLevel, remainingOwn, siblingVolumeOffset, siblingCountOffset);
            if (bookWithdrawn == nominal) return update;
            return new Update<>(before, after, BookMutation.withdrawn(transaction, before.pricePerItem(), bookWithdrawn));
        }

        boolean filledMore = after.filledAmount() > before.filledAmount();
        int filledDelta = filledMore ? after.filledAmount() - before.filledAmount() : 0;

        if (after.hasExpired()) {
            int totalNominal = before.unfilledAmount();
            int totalBook = bookDecrement(before, after, totalNominal, liveLevel, remainingOwn, siblingVolumeOffset, siblingCountOffset);
            if (totalBook == totalNominal) return update;
            int adjustedWithdrawn = Math.max(0, totalBook - filledDelta);
            BookMutation<O> mutation = filledMore
                    ? BookMutation.filled(after.id(), transaction, after.pricePerItem(), filledDelta, after.isFilled())
                    : BookMutation.none();
            if (adjustedWithdrawn > 0) {
                mutation = mutation.then(BookMutation.withdrawn(transaction, after.pricePerItem(), adjustedWithdrawn));
            }
            return new Update<>(before, after, mutation);
        }

        int bookFill = bookDecrement(before, after, filledDelta, liveLevel, remainingOwn, siblingVolumeOffset, siblingCountOffset);
        if (bookFill == filledDelta && !(update.mutation() instanceof BookMutation.None)) {
            return update;
        }
        if (bookFill <= 0) {
            return update.mutation() instanceof BookMutation.None
                    ? update
                    : new Update<>(before, after, BookMutation.none());
        }
        return new Update<>(before, after, BookMutation.filled(after.id(), transaction, after.pricePerItem(), bookFill, after.isFilled()));
    }

    private static @Nullable PriceGroup touchedGroup(@NotNull OrderDelta<?> delta) {
        return switch (delta) {
            case Place<?> p when p.order().hasKnownPrice() -> PriceGroup.of(p.order());
            default -> {
                Order before = beforeOf(delta);
                yield before != null && before.hasKnownPrice() ? PriceGroup.of(before) : null;
            }
        };
    }

    private static long signedBookOffset(@NotNull OrderDelta<?> delta, @NotNull PriceGroup group) {
        if (delta.mutation() instanceof BookMutation.None) return 0L;
        return switch (delta) {
            case Place<?> p when p.order().hasKnownPrice() && PriceGroup.of(p.order()).equals(group) ->
                    Math.max(0L, p.order().unfilledAmount());
            case Swap<?> ignored -> 0L;
            default -> {
                Order before = beforeOf(delta);
                Order after = delta.result();
                if (before == null || after == null || !before.isOpen() || !before.hasKnownPrice()
                        || !PriceGroup.of(before).equals(group)) {
                    yield 0L;
                }
                if (delta.mutation() instanceof BookMutation.Decrement<?> decrement) {
                    yield -Math.max(0L, decrement.amount());
                }
                int afterUnfilled = staysOnSameLevel(before, after) ? Math.max(0, after.unfilledAmount()) : 0;
                yield -Math.max(0L, before.unfilledAmount() - afterUnfilled);
            }
        };
    }

    private static int signedCountOffset(@NotNull OrderDelta<?> delta, @NotNull PriceGroup group) {
        if (delta.mutation() instanceof BookMutation.None) return 0;
        if (delta instanceof Place<?> p && p.order().isOpen() && p.order().hasKnownPrice()
                && PriceGroup.of(p.order()).equals(group)) {
            return 1;
        }
        Order before = beforeOf(delta);
        Order after = delta.result();
        if (before == null || after == null || !before.isOpen() || !before.hasKnownPrice()
                || !PriceGroup.of(before).equals(group)) {
            return 0;
        }
        return staysOnSameLevel(before, after) ? 0 : -1;
    }

    private static boolean staysOnSameLevel(@NotNull Order before, @NotNull Order after) {
        return after.isOpen()
                && before.hasKnownPrice() && after.hasKnownPrice()
                && Order.forExactPrice(before.pricePerItem()).test(after);
    }

    private static java.util.Optional<PriceLevel<?>> queryLevel(@NotNull Order order) {
        var transaction = TransactionType.of(order.side(), TransactionType.Method.ORDER);
        return BazaarDataQuery.product(order.productId())
                .flatMap(book -> book.side(transaction).at(order.pricePerItem()));
    }

    private static @NotNull PriceLevel.Occupancy remainingOccupancyAt(
            @NotNull Order before,
            @NotNull Order after,
            @NotNull List<Order> orders) {
        var predicate = Order.forProduct(before.productId(), before.side())
                .and(Order.forExactPrice(before.pricePerItem()));
        PriceLevel.Occupancy others = orders.stream()
                .filter(Order::isOpen)
                .filter(o -> !o.id().equals(before.id()))
                .filter(predicate)
                .collect(PriceLevel.Occupancy.summing(Order::occupancy));
        return staysOnSameLevel(before, after) ? others.plus(after.occupancy()) : others;
    }

    /**
     * Book mutation only — no storage write, no {@link UserOrderEvent}.
     * Used by instant deals, which consume book volume but leave no tracked order.
     */
    record BookOnly<O extends BazaarDataOrigin>(String productId, BookMutation<O> mutation) implements OrderDelta<O> {}

    /**
     * New order enters storage. Triggers reindex and {@link UserOrderEvent.Placed}.
     *
     * <p>Attributes nothing: a crossing placement's fill leaves the opposite side's levels,
     * never the level this order rests on, and any tracked makers in the walked levels are
     * inferred normally.
     */
    record Place<O extends BazaarDataOrigin>(Order order, BookMutation<O> mutation) implements OrderDelta<O> {
        public String productId() {
            return order.productId();
        }

        @Override
        public @NotNull Order result() {
            return order;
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
            Order before,
            Order after,
            BookMutation<O> mutation
    ) implements OrderDelta<O> {
        public String productId() {
            return before.productId();
        }

        @Override
        public @NotNull Order result() {
            return after;
        }

        /** Constructs an {@link Update} for any before/after order transition and its book mutation. */
        public static <O extends BazaarDataOrigin> Update<O> of(Order before, Order after, BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /**
         * Convenience factory for a fill transition. When the fill's volume left a book
         * level, {@code mutation} carries the {@link BookMutation#filled} decrement naming
         * the order, which is what attributes it to that level. An inferred fill carries none.
         */
        public static <O extends BazaarDataOrigin> Update<O> fill(Order before, Order after, BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /** Convenience factory for an expiry transition. */
        public static <O extends BazaarDataOrigin> Update<O> expiry(Order before, Order after, BookMutation<O> mutation) {
            return new Update<>(before, after, mutation);
        }

        /** Convenience factory for a claim transition. Always {@link BookMutation#none()} — a claim never touches the book. */
        public static <O extends BazaarDataOrigin> Update<O> claim(Order before, Order after) {
            return new Update<>(before, after, BookMutation.none());
        }

        /** Builds all {@link UserOrderEvent}s implied by transitioning from {@link #before()} to {@code resolved}. */
        public List<UserOrderEvent> events(@NotNull Order resolved, @NotNull ProfileKey key) {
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
    record Evict<O extends BazaarDataOrigin>(Order before, Order after, BookMutation<O> mutation) implements OrderDelta<O> {
        public String productId() {
            return after.productId();
        }

        @Override
        public @NotNull Order result() {
            return after;
        }

        /** Builds {@link UserOrderEvent.Claimed} (if claimed amount advanced) and {@link UserOrderEvent.Cancelled}. */
        public List<UserOrderEvent> events(@NotNull ProfileKey key) {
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
            Order buyBefore,
            Order buyAfter,
            Order newSell,
            BookMutation<O> mutation
    ) implements OrderDelta<O> {
        public String productId() {
            return buyBefore.productId();
        }

        @Override
        public @NotNull Order result() {
            return newSell;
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
