package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderFill;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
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
public sealed interface OrderRequest<O extends BazaarDataOrigin.OrderAction> extends Describable
        permits OrderRequest.Place, OrderRequest.Claim, OrderRequest.Cancel, OrderRequest.Flip {

    UUID id();

    long timestamp();

    String productId();

    O origin(long timestamp);

    /**
     * {@code true} when {@code this} and {@code other} represent the same in-flight user action
     * (e.g. spam-clicking the same confirm, cancel, claim, or flip control before settlement).
     */
    default boolean sameSubject(@NotNull OrderRequest<?> other) {
        return switch (this) {
            case Place a when other instanceof Place b ->
                    Math.abs(a.timestamp() - b.timestamp()) < Place.DEDUP_WINDOW_MS
                            && a.info().productId().equals(b.info().productId())
                            && a.info().side() == b.info().side()
                            && a.info().volume() == b.info().volume()
                            && a.info().price().equals(b.info().price());
            case Claim a when other instanceof Claim b -> a.target().id().equals(b.target().id());
            case Cancel a when other instanceof Cancel b -> a.target().id().equals(b.target().id());
            case Flip a when other instanceof Flip b -> a.targetBuy().id().equals(b.targetBuy().id());
            default -> false;
        };
    }

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Place place -> "Place[%s %s %dx@%s]".formatted(
                    place.info().productId(), place.info().side(),
                    place.info().volume(), Describable.formatPrice(place.info().getPricePerItem()));
            case Claim claim -> "Claim[%s %s projected=%s]".formatted(
                    claim.target().productId(), claim.target().side(),
                    claim.projectedClaim().isPresent() ? claim.projectedClaim().getAsInt() : "unknown");
            case Cancel cancel -> "Cancel[%s %s %dx@%s]".formatted(
                    cancel.target().productId(), cancel.target().side(),
                    cancel.target().originalAmount(),
                    cancel.target().hasKnownPrice() ? Describable.formatPrice(cancel.target().pricePerItem()) : "<unknown>");
            case Flip flip -> "Flip[%s %dx buy@%s -> sell@%s]".formatted(
                    flip.targetBuy().productId(), flip.targetBuy().unclaimedFilled(),
                    flip.targetBuy().hasKnownPrice() ? Describable.formatPrice(flip.targetBuy().pricePerItem()) : "<unknown>",
                    Describable.formatPrice(flip.sellPrice()));
        };
    }

    /** Request to place a new buy order or sell offer. */
    record Place(@NotNull UUID id, long timestamp, @NotNull OrderInfo info)
            implements OrderRequest<BazaarDataOrigin.OrderPlaced> {
        /** Debounce window preventing confirm-button spam clicks without dropping rapid repeat orders. */
        public static final long DEDUP_WINDOW_MS = 500L;

        @Override
        public String productId() {
            return info.productId();
        }

        @Override
        public BazaarDataOrigin.OrderPlaced origin(long ts) {
            return new BazaarDataOrigin.OrderPlaced(ts);
        }

        /**
         * Composes the initial {@link OrderDelta.Place} for a new order, estimating any
         * immediate crossed fill against the opposite book side and composing the matching
         * resting + walk book mutations.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Place<O> compose(
                @NotNull String productId,
                @NotNull TransactionType transaction,
                @NotNull PriceInfo price,
                int volume,
                @NotNull O origin,
                @Nullable ProductData book,
                @NotNull List<Order> storage,
                @NotNull OrderAttribution attribution) {
            var type = transaction.getPriceType();
            var oppositeType = type.opposite();
            boolean knownPrice = !(price instanceof PriceInfo.Unknown);

            long crossed = (book != null && knownPrice)
                    ? BazaarDataQuery.of(book).side(oppositeType).simulate(volume, price.pricePerItem()).filledVolume()
                    : 0L;
            OrderFill initialFill = crossed > 0 ? OrderFill.estimated((int) crossed) : OrderFill.Exact.ZERO;
            OrderStatus initialStatus = OrderStatus.FillState.of((int) crossed, volume, origin.timestamp());
            boolean isFilled = initialStatus instanceof OrderStatus.Filled;

            var slotPosition = OrdersPageLayout.computeScreenSlot(
                    productId, transaction, price, origin.timestamp(), isFilled, storage);
            long expiresAt = origin.timestamp() + Order.ORDER_EXPIRY_MS;

            var order = new Order(
                    UUID.randomUUID(),
                    productId,
                    transaction.getSide(),
                    price,
                    volume,
                    initialFill,
                    0,
                    slotPosition,
                    initialStatus,
                    origin.timestamp(),
                    origin.timestamp(),
                    attribution,
                    Optional.of(expiresAt));

            int resting = (int) (volume - crossed);
            BookMutation<O> mutation = knownPrice
                    ? BookMutation.<O>place(type, price.pricePerItem(), resting)
                            .then(BookMutation.walkUpTo(oppositeType, crossed, price.pricePerItem()))
                    : BookMutation.none();

            return new OrderDelta.Place<>(order, mutation);
        }

        /** Screen-side composer for an observed newly placed order matching a pending placement request. */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Place<O> compose(@NotNull Order placedOrder) {
            var type = TransactionType.of(placedOrder.side(), TransactionType.Method.ORDER).getPriceType();
            var mutation = BookMutation.<O>place(type, placedOrder.pricePerItem(), placedOrder.unfilledAmount())
                    .then(BookMutation.walkUpTo(type.opposite(), placedOrder.filledAmount(), placedOrder.pricePerItem()));

            return new OrderDelta.Place<>(placedOrder, mutation);
        }
    }

    /** Request to claim filled items or coins from an existing order. */
    record Claim(@NotNull UUID id, long timestamp, @NotNull Order target, @NotNull OptionalInt projectedClaim)
            implements OrderRequest<BazaarDataOrigin.OrderClaimed> {

        @Override
        public String productId() {
            return target.productId();
        }

        @Override
        public BazaarDataOrigin.OrderClaimed origin(long ts) {
            return new BazaarDataOrigin.OrderClaimed(ts);
        }

        /** {@code true} when this claim's projected capacity covers all unclaimed fill on {@code liveTarget}. */
        public boolean covers(@NotNull Order liveTarget) {
            return projectedClaim.isEmpty() || projectedClaim.getAsInt() >= liveTarget.unclaimedFilled();
        }

        /**
         * Composes an {@link OrderDelta.Update} for claiming {@code claimedVolume} from
         * {@code liveTarget}. If the claim reveals fill volume not yet recorded, advances
         * fill first and attaches a {@link BookMutation#filled} decrement when still open.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Update<O> compose(
                @NotNull Order liveTarget,
                int claimedVolume,
                @NotNull O origin) {
            int targetClaimed = (int) Math.min(liveTarget.originalAmount(), (long) liveTarget.claimedAmount() + claimedVolume);
            int fillGap = Math.max(0, targetClaimed - liveTarget.filledAmount());

            if (fillGap > 0) {
                var filled = liveTarget.withConfirmedFill(fillGap, origin);
                var claimed = filled.withClaim(claimedVolume, origin);
                var transaction = TransactionType.of(liveTarget.side(), TransactionType.Method.ORDER);

                BookMutation<O> mutation = liveTarget.isOpen()
                        ? BookMutation.filled(liveTarget.id(), transaction, liveTarget.pricePerItem(), fillGap, filled.isFilled())
                        : BookMutation.none();

                return OrderDelta.Update.of(liveTarget, claimed, mutation);
            }

            return OrderDelta.Update.claim(liveTarget, liveTarget.withClaim(claimedVolume, origin));
        }
    }

    /** Request to cancel an existing order with unfilled remainder. */
    record Cancel(@NotNull UUID id, long timestamp, @NotNull Order target)
            implements OrderRequest<BazaarDataOrigin.OrderCancelled> {
        @Override
        public String productId() {
            return target.productId();
        }

        @Override
        public BazaarDataOrigin.OrderCancelled origin(long ts) {
            return new BazaarDataOrigin.OrderCancelled(ts);
        }

        /**
         * Composes an {@link OrderDelta.Evict} for cancelling {@code liveTarget}, settling
         * any unclaimed fill first and withdrawing {@code unfilledAmount()} from the book
         * only when {@code liveTarget.isOpen()}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Evict<O> compose(
                @NotNull Order liveTarget,
                @NotNull O origin) {
            Order settled = liveTarget.unclaimedFilled() > 0
                    ? liveTarget.withClaim(liveTarget.unclaimedFilled(), origin)
                    : liveTarget;
            Order cancelled = settled.cancelled(origin);

            var transaction = TransactionType.of(liveTarget.side(), TransactionType.Method.ORDER);
            BookMutation<O> mutation = liveTarget.isOpen()
                    ? BookMutation.withdrawn(transaction, liveTarget.pricePerItem(), liveTarget.unfilledAmount())
                    : BookMutation.none();

            return new OrderDelta.Evict<>(liveTarget, cancelled, mutation);
        }
    }

    /** Request to flip a filled buy order into a new sell offer at {@code sellPrice}. */
    record Flip(@NotNull UUID id, long timestamp, @NotNull Order targetBuy, double sellPrice) implements OrderRequest<BazaarDataOrigin.OrderFlipped> {
        @Override
        public String productId() {
            return targetBuy.productId();
        }

        @Override
        public BazaarDataOrigin.OrderFlipped origin(long ts) {
            return new BazaarDataOrigin.OrderFlipped(ts);
        }

        /**
         * Screen-side fallback composer: synthesizes the new sell offer using {@code liveBuy.unclaimedFilled()}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> compose(
                @NotNull Order liveBuy,
                @NotNull PriceInfo sellPrice,
                @NotNull O origin,
                @Nullable ProductData book,
                @NotNull List<Order> storage,
                @NotNull OrderAttribution attribution) {
            return compose(liveBuy, liveBuy.unclaimedFilled(), sellPrice, origin, book, storage, attribution);
        }

        /**
         * Chat-side composer: synthesizes the new sell offer for the exact {@code flipVolume}
         * reported by Hypixel and {@code sellPrice}, then delegates to
         * {@link #compose(Order, Order, BazaarDataOrigin.UserPositionEvent)}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> compose(
                @NotNull Order liveBuy,
                int flipVolume,
                @NotNull PriceInfo sellPrice,
                @NotNull O origin,
                @Nullable ProductData book,
                @NotNull List<Order> storage,
                @NotNull OrderAttribution attribution) {
            var transaction = TransactionType.SELL_OFFER;

            long crossed = (book != null && !(sellPrice instanceof PriceInfo.Unknown))
                    ? BazaarDataQuery.of(book).side(transaction.getPriceType().opposite()).simulate(flipVolume, sellPrice.pricePerItem()).filledVolume()
                    : 0L;
            OrderFill initialFill = crossed > 0 ? OrderFill.estimated((int) crossed) : OrderFill.Exact.ZERO;
            OrderStatus initialStatus = OrderStatus.FillState.of((int) crossed, flipVolume, origin.timestamp());
            boolean isFilled = initialStatus instanceof OrderStatus.Filled;

            var slotPosition = OrdersPageLayout.computeScreenSlot(
                    liveBuy.productId(), transaction, sellPrice, origin.timestamp(), isFilled, storage);
            long expiresAt = origin.timestamp() + Order.ORDER_EXPIRY_MS;

            var newSell = new Order(
                    UUID.randomUUID(),
                    liveBuy.productId(),
                    transaction.getSide(),
                    sellPrice,
                    flipVolume,
                    initialFill,
                    0,
                    slotPosition,
                    initialStatus,
                    origin.timestamp(),
                    origin.timestamp(),
                    attribution,
                    Optional.of(expiresAt));

            return compose(liveBuy, newSell, origin);
        }

        /**
         * Screen-side composer: claims {@code liveBuy} in full and composes the resting
         * ask + crossed-bid book mutations for {@code newSell}.
         */
        public static <O extends BazaarDataOrigin.UserPositionEvent> OrderDelta.Swap<O> compose(
                @NotNull Order liveBuy,
                @NotNull Order newSell,
                @NotNull O origin) {
            var claimedBuy = liveBuy.withClaim(liveBuy.unclaimedFilled(), origin);

            BookMutation<O> mutation = newSell.hasKnownPrice()
                    ? BookMutation.<O>place(PriceType.INSTABUY, newSell.pricePerItem(), newSell.unfilledAmount())
                            .then(BookMutation.walkUpTo(PriceType.INSTASELL, newSell.filledAmount(), newSell.pricePerItem()))
                    : BookMutation.none();

            return new OrderDelta.Swap<>(liveBuy, claimedBuy, newSell, mutation);
        }
    }
}
