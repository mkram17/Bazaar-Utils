package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionConfirmationParser;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrdersPageGrid;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;

/**
 * Immutable post-wire Bazaar command recorded in the {@link OrderRequestBuffer} outbox once a
 * client action has been transmitted to Hypixel and awaits settlement.
 *
 * <p>Each variant pairs the client-assigned correlation {@link #id()} and submission snapshot
 * with canonical cross-source {@link OrderDelta} composers so chat and Orders-screen data
 * sources apply identical {@link com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage}
 * and {@link com.github.mkram17.bazaarutils.data.bazaar.book.ProductData} mutations.
 */
@NullMarked
public sealed interface OrderRequest<O extends BazaarDataOrigin.OrderAction> extends Describable
        permits OrderRequest.Place, OrderRequest.Targeted {

    UUID id();

    long timestamp();

    String productId();

    O origin(long timestamp);

    /**
     * Request targeting an existing tracked {@link Order}. Unifies target lookup and
     * state-validity checks across chat and screen data sources without owning their
     * fallback or commit boundaries.
     */
    sealed interface Targeted<O extends BazaarDataOrigin.OrderAction> extends OrderRequest<O>
            permits Claim, Cancel, Flip {

        Order target();

        boolean isTargetValid(Order live);

        @Override
        default String productId() {
            return target().productId();
        }

        /** Finds the live order in {@code storage} matching {@link #target()}'s ID if still valid for this request. */
        default Optional<Order> resolveTarget(List<Order> storage) {
            return Order.findById(storage, target().id()).filter(this::isTargetValid);
        }

        /**
         * Resolves the live target order for screen projection, checking {@link #isTargetValid(Order)}
         * on both the direct ID lookup and the equivalence fallback.
         */
        default Optional<Order> resolveLive(
                Map<UUID, Order> storedById,
                Map<UUID, Order> liveById) {
            Order requestTarget = target();
            if (storedById.containsKey(requestTarget.id())) {
                return Optional.ofNullable(liveById.get(requestTarget.id())).filter(this::isTargetValid);
            }

            return liveById.values().stream()
                    .filter(this::isTargetValid)
                    .filter(order -> order.isFilled() == requestTarget.isFilled())
                    .filter(order -> order.isEquivalentTo(requestTarget))
                    .min(Comparator.comparingLong(Order::placedAt));
        }
    }

    /** Known UI rejection hints attached to pre-wire cancel/claim clicks for OMS fidelity. */
    enum CancelHint implements Describable {
        UNCLAIMED_GOODS("unclaimed goods remaining");

        private final String label;

        CancelHint(String label) {
            this.label = label;
        }

        @Override
        public String describe() {
            return label;
        }
    }

    enum ClaimHint implements Describable {
        NO_INVENTORY_SPACE("insufficient inventory space");

        private final String label;

        ClaimHint(String label) {
            this.label = label;
        }

        @Override
        public String describe() {
            return label;
        }
    }

    enum ClaimDestination {
        INVENTORY,
        SACKS
    }

    /**
     * {@code true} when client-side validation already saw a UI rejection marker or
     * malformed input (so optimistic projection skips this command while chat errors still abort it).
     */
    default boolean expectsRejection() {
        return false;
    }

    /**
     * {@code true} when {@code this} and {@code other} represent the same in-flight user action
     * (e.g. spam-clicking the same confirm, cancel, claim, or flip control before settlement).
     */
    default boolean sameSubject(OrderRequest<?> other) {
        if (this.expectsRejection() != other.expectsRejection()) return false;

        return switch (this) {
            case Place a when other instanceof Place b ->
                    Math.abs(a.timestamp() - b.timestamp()) < Place.DEDUP_WINDOW_MS
                            && a.confirmation().sameSubject(b.confirmation());
            case Claim a when other instanceof Claim b -> a.target().id().equals(b.target().id());
            case Cancel a when other instanceof Cancel b -> a.target().id().equals(b.target().id());
            case Flip a when other instanceof Flip b -> a.target().id().equals(b.target().id());
            default -> false;
        };
    }

    default String shortId() {
        return id().toString().substring(0, 8);
    }

    @Override
    default String describe() {
        return switch (this) {
            case Place place -> "Place[%s]".formatted(place.confirmation().describe());
            case Claim claim -> "Claim[#%s %s %s%s projected=%s%s]".formatted(
                    claim.target().shortId(),
                    claim.target().productId(), claim.target().side(),
                    claim.destination() == ClaimDestination.SACKS ? " ->sacks" : "",
                    claim.projectedClaim().isPresent() ? claim.projectedClaim().getAsInt() : "unknown",
                    claim.rejectionHint() != null ? " (" + claim.rejectionHint().describe() + ")" : "");
            case Cancel cancel -> "Cancel[#%s %s %s %dx@%s%s]".formatted(
                    cancel.target().shortId(),
                    cancel.target().productId(), cancel.target().side(),
                    cancel.target().originalAmount(),
                    cancel.target().price().describe(),
                    cancel.rejectionHint() != null ? " (" + cancel.rejectionHint().describe() + ")" : "");
            case Flip flip -> "Flip[#%s %s %dx buy@%s -> sell@%s]".formatted(
                    flip.target().shortId(),
                    flip.target().productId(), flip.target().unclaimedFilled(),
                    flip.target().price().describe(),
                    flip.priceInput().describe());
        };
    }

    /** Request to place a new buy order or sell offer (carrying either a valid or UI-rejected draft). */
    record Place(
            UUID id,
            long timestamp,
            TransactionConfirmationParser.ParsedConfirmation.Submitted confirmation
    ) implements OrderRequest<BazaarDataOrigin.OrderPlaced> {
        /** Debounce window preventing confirm-button spam clicks without dropping rapid repeat orders. */
        public static final long DEDUP_WINDOW_MS = 500L;

        public Place(UUID id, long timestamp, OrderInfo info) {
            this(id, timestamp, new TransactionConfirmationParser.ParsedConfirmation.Valid(info));
        }

        @Override
        public String productId() {
            return Objects.requireNonNullElse(confirmation.productId(), confirmation.name());
        }

        public TransactionType.Side side() {
            return confirmation.side();
        }

        public Optional<OrderInfo> orderInfo() {
            return confirmation.orderInfo();
        }

        public Optional<OrderInfo> validInfo() {
            return confirmation.validInfo();
        }

        @Override
        public boolean expectsRejection() {
            return confirmation.expectsRejection();
        }

        @Override
        public BazaarDataOrigin.OrderPlaced origin(long ts) {
            return new BazaarDataOrigin.OrderPlaced(ts);
        }

        /** Matches this placement request against observed product, side, and volume. */
        public boolean matches(String productId, TransactionType transaction, int volume) {
            if (expectsRejection()) return false;

            var info = orderInfo().orElse(null);
            if (info == null) return false;

            return info.productId().equals(productId)
                    && info.side() == transaction.getSide()
                    && info.volume() == volume;
        }

        /** Screen-side composer for an observed newly placed order matching a pending placement request. */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Place<O> compose(Order placedOrder) {
            if (!placedOrder.hasKnownPrice()) return new OrderDelta.Place<>(placedOrder, BookMutation.none());

            var type = TransactionType.of(placedOrder.side(), TransactionType.Method.ORDER).getPriceType();
            var mutation = BookMutation.<O>place(type, placedOrder.pricePerItem(), placedOrder.unfilledAmount())
                    .then(BookMutation.walkUpTo(type.opposite(), placedOrder.filledAmount(), placedOrder.pricePerItem()));

            return new OrderDelta.Place<>(placedOrder, mutation);
        }

        /**
         * Composes the initial {@link OrderDelta.Place} for a new order, estimating any
         * immediate crossed fill against the opposite book side and composing the matching
         * resting + walk book mutations.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Place<O> compose(
                String productId,
                TransactionType transaction,
                PriceInfo price,
                int volume,
                O origin,
                @Nullable ProductBook book,
                List<Order> storage,
                OrderAttribution attribution) {
            var type = transaction.getPriceType();
            var oppositeType = type.opposite();
            boolean knownPrice = !(price instanceof PriceInfo.Unknown);

            long crossed = (book != null && knownPrice)
                    ? book.side(oppositeType).simulate(volume, price.pricePerItem()).filledVolume()
                    : 0L;
            OrderProgress initialProgress = OrderProgress.predicted((int) crossed);
            OrderStatus initialStatus = OrderStatus.FillState.of((int) crossed, volume, origin.timestamp());

            var slotPosition = OrdersPageGrid.computeScreenSlot(
                    productId, transaction, price, origin.timestamp(),
                    initialStatus instanceof OrderStatus.Filled, storage);
            long expiresAt = origin.timestamp() + Order.ORDER_EXPIRY_MS;

            var order = new Order(
                    UUID.randomUUID(),
                    productId,
                    transaction.getSide(),
                    price,
                    volume,
                    initialProgress,
                    slotPosition,
                    initialStatus,
                    origin.timestamp(),
                    origin.timestamp(),
                    attribution,
                    OptionalLong.of(expiresAt));

            int resting = (int) (volume - crossed);
            BookMutation<O> mutation = knownPrice
                    ? BookMutation.<O>place(type, price.pricePerItem(), resting)
                            .then(BookMutation.walkUpTo(oppositeType, crossed, price.pricePerItem()))
                    : BookMutation.none();

            return new OrderDelta.Place<>(order, mutation);
        }
    }

    /** Request to claim filled items or coins from an existing order. */
    record Claim(
            UUID id,
            long timestamp,
            Order target,
            OptionalInt projectedClaim,
            ClaimDestination destination,
            @Nullable ClaimHint rejectionHint
    ) implements Targeted<BazaarDataOrigin.OrderClaimed> {
        public Claim(UUID id, long timestamp, Order target, OptionalInt projectedClaim) {
            this(id, timestamp, target, projectedClaim, ClaimDestination.INVENTORY, null);
        }

        @Override
        public boolean expectsRejection() {
            return rejectionHint != null;
        }

        @Override
        public boolean isTargetValid(Order live) {
            return live.isActionable();
        }

        @Override
        public BazaarDataOrigin.OrderClaimed origin(long ts) {
            return new BazaarDataOrigin.OrderClaimed(ts);
        }

        /** Matches this claim request against observed product, side, price, and claimed volume capacity. */
        public boolean matches(
                String productId,
                TransactionType transaction,
                PriceInfo price,
                int volume) {
            if (expectsRejection()) return false;

            return target.productId().equals(productId)
                    && target.side() == transaction.getSide()
                    && Order.forPrice(price).test(target)
                    && OrderMatcher.hasUnclaimedCapacity(target, volume);
        }

        /** {@code true} when this claim's projected capacity covers all unclaimed fill on {@code liveTarget}. */
        public boolean covers(Order liveTarget) {
            return projectedClaim.isEmpty() || projectedClaim.getAsInt() >= liveTarget.unclaimedFilled();
        }

        /**
         * Composes an {@link OrderDelta.Update} for claiming {@code claimedVolume} from
         * {@code liveTarget} with {@link OrderProgress.ClaimDrain#FULL} convergence.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Update<O> compose(
                Order liveTarget,
                int claimedVolume,
                O origin) {
            return compose(liveTarget, claimedVolume, OrderProgress.ClaimDrain.FULL, origin);
        }

        /**
         * Composes an {@link OrderDelta.Update} for claiming {@code claimedVolume} from
         * {@code liveTarget}. If the claim reveals fill volume not yet recorded, advances
         * fill first and attaches a {@link BookMutation#filled} decrement when still open.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Update<O> compose(
                Order liveTarget,
                int claimedVolume,
                OrderProgress.ClaimDrain drain,
                O origin) {
            int targetClaimed = (int) Math.min(liveTarget.originalAmount(), (long) liveTarget.claimedAmount() + claimedVolume);
            int fillGap = Math.max(0, targetClaimed - liveTarget.filledAmount());
            if (fillGap > 0) {
                int confirmedGap = Math.max(0, targetClaimed - liveTarget.progress().confirmedFilledAmount());
                var filled = liveTarget.withConfirmedFill(confirmedGap, origin);
                var claimed = filled.withClaim(claimedVolume, drain, origin);
                var transaction = TransactionType.of(liveTarget.side(), TransactionType.Method.ORDER);

                BookMutation<O> mutation = liveTarget.isOpen() && liveTarget.hasKnownPrice()
                        ? BookMutation.filled(liveTarget.id(), transaction, liveTarget.pricePerItem(), fillGap, filled.isFilled())
                        : BookMutation.none();

                return OrderDelta.Update.of(liveTarget, claimed, mutation);
            }

            return OrderDelta.Update.claim(liveTarget, liveTarget.withClaim(claimedVolume, drain, origin));
        }

        /**
         * Composes a terminal full claim for an order proven fully claimed by screen absence,
         * confirming any speculative predicted fill rather than finalizing with zero claimed units.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Update<O> composeFullClaim(
                Order liveTarget,
                O origin) {
            int remainingToClaim = Math.max(0, liveTarget.originalAmount() - liveTarget.claimedAmount());
            if (remainingToClaim > 0) {
                return compose(liveTarget, remainingToClaim, OrderProgress.ClaimDrain.FULL, origin);
            }

            Order confirmed = liveTarget.confirmFill(origin);

            return OrderDelta.Update.claim(liveTarget, confirmed.withClaim(0, OrderProgress.ClaimDrain.FULL, origin));
        }
    }

    /** Request to cancel an existing order with unfilled remainder (or UI-rejected filled cancel click). */
    record Cancel(
            UUID id,
            long timestamp,
            Order target,
            @Nullable CancelHint rejectionHint
    ) implements Targeted<BazaarDataOrigin.OrderCancelled> {
        public Cancel(UUID id, long timestamp, Order target) {
            this(id, timestamp, target, null);
        }

        @Override
        public boolean expectsRejection() {
            return rejectionHint != null;
        }

        @Override
        public boolean isTargetValid(Order live) {
            return live.isCancellable();
        }

        @Override
        public BazaarDataOrigin.OrderCancelled origin(long ts) {
            return new BazaarDataOrigin.OrderCancelled(ts);
        }

        /** Matches this cancel request against optional product, side, and refunded amount. */
        public boolean matches(
                @Nullable String productId,
                TransactionType transaction,
                OrderRefund refunded) {
            if (expectsRejection()) return false;

            return OrderMatcher.matchesCancelRefund(target, productId, transaction.getSide(), refunded);
        }

        /**
         * Composes an {@link OrderDelta.Evict} for cancelling {@code liveTarget}, settling
         * any unclaimed fill first and withdrawing {@code unfilledAmount()} from the book
         * only when {@code liveTarget.isOpen()}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Evict<O> compose(
                Order liveTarget,
                O origin) {
            return compose(liveTarget, origin, null);
        }

        /** Refund-aware overload using {@link OrderRefund#unitsFor(Order)} when available. */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Evict<O> compose(
                Order liveTarget,
                O origin,
                @Nullable OrderRefund refunded) {
            Order settled = liveTarget.unclaimedFilled() > 0
                    ? liveTarget.withClaim(liveTarget.unclaimedFilled(), origin)
                    : liveTarget;
            Order cancelled = settled.cancelled(origin);

            var transaction = TransactionType.of(liveTarget.side(), TransactionType.Method.ORDER);
            int withdrawn = refunded != null
                    ? refunded.unitsFor(liveTarget).orElse(liveTarget.unfilledAmount())
                    : liveTarget.unfilledAmount();
            BookMutation<O> mutation = liveTarget.isOpen() && liveTarget.hasKnownPrice() && withdrawn > 0
                    ? BookMutation.withdrawn(transaction, liveTarget.pricePerItem(), withdrawn)
                    : BookMutation.none();

            return new OrderDelta.Evict<>(liveTarget, cancelled, mutation);
        }
    }

    /** Request to flip a filled buy order into a new sell offer using {@code priceInput}. */
    record Flip(
            UUID id,
            long timestamp,
            Order target,
            TransactionConfirmationParser.ParsedFlipPrice.Submitted priceInput
    ) implements Targeted<BazaarDataOrigin.OrderFlipped> {
        public Flip(UUID id, long timestamp, Order target, double sellPrice) {
            this(id, timestamp, target, new TransactionConfirmationParser.ParsedFlipPrice.Valid(sellPrice));
        }

        public OptionalDouble validSellPrice() {
            return priceInput.validPrice();
        }

        @Override
        public boolean expectsRejection() {
            return priceInput.expectsRejection();
        }

        @Override
        public boolean isTargetValid(Order live) {
            return live.isFlippable();
        }

        @Override
        public BazaarDataOrigin.OrderFlipped origin(long ts) {
            return new BazaarDataOrigin.OrderFlipped(ts);
        }

        /** Matches this flip request against observed product and flipped volume within truncation bounds. */
        public boolean matches(String productId, int flipVolume) {
            if (expectsRejection()) return false;

            return target().productId().equals(productId)
                    && target().progress().confirmedUnclaimed().spanWith(target().progress().predictedUnclaimed()).contains(flipVolume);
        }

        /** Simulates immediate crossed volume against resting bids for a flipped sell offer. */
        public static long simulateCrossed(@Nullable ProductBook book, PriceInfo sellPrice, int flipVolume) {
            if (book == null || sellPrice instanceof PriceInfo.Unknown) return 0L;

            return book.side(PriceType.INSTASELL)
                    .simulate(flipVolume, sellPrice.pricePerItem())
                    .filledVolume();
        }

        /**
         * Screen-side off-screen composer: synthesizes a flipped sell offer already proven to
         * sort past {@link OrdersPageGrid#MAX_SIDE_CAPACITY}, clamping its slot off-screen
         * even if untracked co-op offers caused {@code activeOrders} to undercount visible sells.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> composeOffScreen(
                Order liveBuy,
                PriceInfo sellPrice,
                long crossed,
                O origin,
                List<Order> activeOrders,
                OrderAttribution attribution) {
            int flipVolume = liveBuy.unclaimedFilled();
            OrderStatus initialStatus = OrderStatus.FillState.of((int) crossed, flipVolume, origin.timestamp());

            var computed = OrdersPageGrid.computeScreenSlot(
                    liveBuy.productId(), TransactionType.SELL_OFFER, sellPrice, origin.timestamp(),
                    initialStatus instanceof OrderStatus.Filled, activeOrders);
            OrderSlotPosition slotPosition = computed instanceof OrderSlotPosition.OnScreen
                    ? new OrderSlotPosition.OffScreen(OrdersPageGrid.MAX_SIDE_CAPACITY)
                    : computed;

            return compose(
                    liveBuy,
                    buildNewSell(liveBuy, flipVolume, sellPrice, crossed, initialStatus, slotPosition, origin, attribution),
                    origin);
        }

        /**
         * Screen-side composer: claims {@code liveBuy} in full and composes the resting
         * ask + crossed-bid book mutations for {@code newSell}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> compose(
                Order liveBuy,
                Order newSell,
                O origin) {
            var claimedBuy = liveBuy.withClaim(liveBuy.unclaimedFilled(), origin);

            BookMutation<O> mutation = newSell.hasKnownPrice()
                    ? BookMutation.<O>place(PriceType.INSTABUY, newSell.pricePerItem(), newSell.unfilledAmount())
                            .then(BookMutation.walkUpTo(PriceType.INSTASELL, newSell.filledAmount(), newSell.pricePerItem()))
                    : BookMutation.none();

            return new OrderDelta.Swap<>(liveBuy, claimedBuy, newSell, mutation);
        }

        /**
         * Chat-side composer: synthesizes the new sell offer for the exact {@code flipVolume}
         * reported by Hypixel and {@code sellPrice}, then delegates to
         * {@link #compose(Order, Order, BazaarDataOrigin.UserPositionEvent)}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> compose(
                Order liveBuy,
                int flipVolume,
                PriceInfo sellPrice,
                O origin,
                @Nullable ProductBook book,
                List<Order> storage,
                OrderAttribution attribution) {
            long crossed = simulateCrossed(book, sellPrice, flipVolume);
            OrderStatus initialStatus = OrderStatus.FillState.of((int) crossed, flipVolume, origin.timestamp());

            var slotPosition = OrdersPageGrid.computeScreenSlot(
                    liveBuy.productId(), TransactionType.SELL_OFFER, sellPrice, origin.timestamp(),
                    initialStatus instanceof OrderStatus.Filled, storage);

            return compose(
                    liveBuy,
                    buildNewSell(liveBuy, flipVolume, sellPrice, crossed, initialStatus, slotPosition, origin, attribution),
                    origin);
        }

        private static Order buildNewSell(
                Order liveBuy,
                int flipVolume,
                PriceInfo sellPrice,
                long crossed,
                OrderStatus initialStatus,
                OrderSlotPosition slotPosition,
                BazaarDataOrigin.UserPositionEvent origin,
                OrderAttribution attribution) {
            OrderProgress initialProgress = OrderProgress.predicted((int) crossed);
            long expiresAt = origin.timestamp() + Order.ORDER_EXPIRY_MS;

            return new Order(
                    UUID.randomUUID(),
                    liveBuy.productId(),
                    TransactionType.SELL_OFFER.getSide(),
                    sellPrice,
                    flipVolume,
                    initialProgress,
                    slotPosition,
                    initialStatus,
                    origin.timestamp(),
                    origin.timestamp(),
                    attribution,
                    OptionalLong.of(expiresAt));
        }
    }
}
