package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.mojang.serialization.Codec;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Immutable snapshot of a player's tracked Bazaar order.
 *
 * <p>{@code id} is a random {@link UUID} assigned at synthesis time — not a Hypixel identifier.
 * Stable across the order's lifetime; never reused after eviction.
 *
 * <p>{@code price} is a {@link PriceInfo} carrying both the per-unit price and its provenance
 * precision ({@link PriceInfo.Exact}, {@link PriceInfo.Implied}, or {@link PriceInfo.Unknown}).
 * Exact prices compare strictly; implied prices compare within their combined tolerance bands via
 * {@link PriceInfo#matches}; unknown prices match nothing until observed on screen.
 */
@GenerateCodec
public record Order(
        @NotNull UUID id,
        @NotNull String productId,
        @NotNull TransactionType.Side side,
        @NotNull PriceInfo price,
        int originalAmount,
        @NotNull OrderProgress progress,
        @NotNull OrderSlotPosition slotPosition,
        @NotNull OrderStatus status,
        long placedAt,
        long lastUpdatedAt,
        @NotNull OrderAttribution attribution,
        @NotNull OptionalLong expiresAt
) implements Describable, Debuggable.Item {
    /** Standard Hypixel Bazaar order lifetime: 7 days in milliseconds. */
    public static final long ORDER_EXPIRY_MS = 7L * 24 * 3_600_000L;

    public static final Codec<Order> CODEC = OrderCodec.CODEC;

    public Order {
        if (originalAmount <= 0) {
            throw new IllegalArgumentException("Order originalAmount must be positive: " + originalAmount);
        }
        if (progress.filledAmount() < 0 || progress.filledAmount() > originalAmount) {
            throw new IllegalArgumentException(
                    "Order fill amount (%d) must be in [0, %d]".formatted(progress.filledAmount(), originalAmount));
        }
        if ((status instanceof OrderStatus.Terminal) != (slotPosition instanceof OrderSlotPosition.Terminal)) {
            throw new IllegalArgumentException(
                    "Order status (%s) and slotPosition (%s) must agree on terminality"
                            .formatted(status.describe(), slotPosition.describe()));
        }
    }

    // ── Progress & price shortcuts ────────────────────────────────────────────

    public int filledAmount() {
        return progress.filledAmount();
    }

    public int claimedAmount() {
        return progress.claimedAmount();
    }

    /** {@code true} when {@link #price()} carries a known numeric price. */
    public boolean hasKnownPrice() {
        return !(price instanceof PriceInfo.Unknown);
    }

    /** Per-unit price in coins. Only valid when {@link #hasKnownPrice()} is {@code true}. */
    public double pricePerItem() {
        return price.pricePerItem();
    }

    // ── Computed quantities ───────────────────────────────────────────────────

    /** Units not yet filled. */
    public int unfilledAmount() {
        return originalAmount - progress.filledAmount();
    }

    /** Remaining unfilled units with closed interval bounds preserved when confirmed fill is truncated. */
    public @NotNull UnitCount unfilled() {
        return progress.unfilled(originalAmount);
    }

    /** Units (BUY) or coin batches (SELL, batch = price per unit) that have been filled but not yet claimed. */
    public int unclaimedFilled() {
        return progress.confirmedUnclaimed().amount();
    }

    /** Returns the known expiry, or {@code placedAt + 7 days} if none has been observed yet. */
    public long effectiveExpiresAt() {
        return expiresAt.orElse(placedAt + ORDER_EXPIRY_MS);
    }

    // ── Position predicates ───────────────────────────────────────────────────

    /**
     * {@code true} when the order is currently rendered on the Orders page
     * ({@link OrderSlotPosition.OnScreen}).
     */
    public boolean isVisible() {
        return slotPosition.isVisible();
    }

    // ── Fill priority ─────────────────────────────────────────────────────────

    /**
     * Returns a comparator ordering orders resting on {@code type}'s side of the book by the
     * priority the market fills them: best price first — highest when
     * {@link PriceType#higherIsBetter()}, lowest otherwise — then earliest {@code placedAt}.
     *
     * <p>{@code type} names the side the orders rest on, not the player's intent: buy orders rest
     * on the {@code INSTASELL} (bid) side, so pass {@link TransactionType#getPriceType()} of the
     * order transaction rather than reasoning from "buy" or "sell".
     */
    public static @NotNull Comparator<Order> byFillPriority(@NotNull PriceType type) {
        Comparator<Order> byPrice = Comparator.comparing(Order::hasKnownPrice, Comparator.reverseOrder())
                .thenComparing((a, b) -> {
                    if (!a.hasKnownPrice()) return 0;
                    return type.higherIsBetter()
                            ? Double.compare(b.pricePerItem(), a.pricePerItem())
                            : Double.compare(a.pricePerItem(), b.pricePerItem());
                });

        return byPrice
                .thenComparing(Comparator.comparingInt(Order::filledAmount).reversed()) // partial fills lead the FIFO queue at this price
                .thenComparingLong(Order::placedAt); // FIFO tiebreak
    }

    // ── Status & filter predicates ────────────────────────────────────────────

    /** Finds the first order in {@code list} matching {@code id}. */
    public static @NotNull Optional<Order> findById(@NotNull List<Order> list, @NotNull UUID id) {
        return list.stream().filter(order -> order.id().equals(id)).findFirst();
    }

    /** Matches orders for {@code productId}, regardless of side. */
    public static @NotNull Predicate<Order> forProduct(@NotNull String productId) {
        return order -> order.productId().equals(productId);
    }

    /** @see #forProduct(String) — narrowed to orders on {@code side}. */
    public static @NotNull Predicate<Order> forProduct(@NotNull String productId, @NotNull TransactionType.Side side) {
        return forProduct(productId).and(order -> order.side() == side);
    }

    /** Matches orders with exact IEEE equality on {@code pricePerItem}. */
    public static @NotNull Predicate<Order> forExactPrice(double price) {
        return order -> order.hasKnownPrice() && Double.compare(order.pricePerItem(), price) == 0;
    }

    /** Matches orders resting at {@code price} using the order's {@link PriceInfo#matches(double)} precision. */
    public static @NotNull Predicate<Order> forPrice(double price) {
        return order -> order.price().matches(price);
    }

    /** Matches orders resting at {@code reference}'s price using symmetric {@link PriceInfo#matches(PriceInfo)} precision. */
    public static @NotNull Predicate<Order> forPrice(@NotNull PriceInfo reference) {
        return order -> order.price().matches(reference);
    }

    /** Aggregate {@link PriceLevel.Occupancy} contributed by this single order's unfilled units. */
    public @NotNull PriceLevel.Occupancy occupancy() {
        if (isFilled()) return PriceLevel.Occupancy.EMPTY;

        UnitCount rem = unfilled();
        return rem.max() > 0 ? PriceLevel.Occupancy.of(rem, 1) : PriceLevel.Occupancy.EMPTY;
    }

    /**
     * Folds the {@link PriceLevel.Occupancy} across every open order in {@code orders}
     * matching {@code productId}, {@code side}, and exact unit {@code price}.
     */
    public static @NotNull PriceLevel.Occupancy openOccupancyAt(
            @NotNull List<Order> orders,
            @NotNull String productId,
            @NotNull TransactionType.Side side,
            double price) {
        return orders.stream()
                .filter(Order::isOpen)
                .filter(Order.forProduct(productId, side))
                .filter(Order.forExactPrice(price))
                .collect(PriceLevel.Occupancy.summing(Order::occupancy));
    }

    public boolean isBuyOrder() {
        return side == TransactionType.Side.BUY;
    }

    public boolean isSellOffer() {
        return side == TransactionType.Side.SELL;
    }

    public boolean hasExpired() {
        return status instanceof OrderStatus.Expired;
    }

    /**
     * {@code true} when the order still has a live position resting in the book —
     * {@link OrderStatus.Set} or {@link OrderStatus.Partial}. Always {@code false}
     * once expired, regardless of what it interrupted — an expired position has
     * already left the book.
     */
    public boolean isOpen() {
        return status instanceof OrderStatus.BookState;
    }

    /**
     * {@code true} when every unit has filled — delegates to {@link OrderStatus#isFilled()},
     * which looks through an {@link OrderStatus.Expired} to whatever it interrupted.
     */
    public boolean isFilled() {
        return status.isFilled();
    }

    /**
     * {@code true} when filled volume remains unclaimed, independent of whether the order
     * is currently visible on-screen.
     */
    public boolean hasUnclaimedFill() {
        return progress.hasUnclaimedFill();
    }

    /**
     * {@code true} when the order still has unfilled volume to return and no unclaimed
     * fill outstanding. Unlike {@link #isOpen()}, this looks through
     * {@link OrderStatus.Expired} via {@link OrderStatus#hasUnfilledRemainder()} — an
     * expired order that interrupted a partial fill is still cancellable once its
     * filled portion is claimed, exactly like a still-open one.
     */
    public boolean isCancellable() {
        return status.hasUnfilledRemainder() && !hasUnclaimedFill();
    }

    /**
     * {@code true} when this BUY order can be flipped.
     *
     * <p>Conditions (all must hold):
     * <ol>
     *   <li>Side is BUY.</li>
     *   <li>Status is {@link OrderStatus.Filled} (or {@link OrderStatus.Expired} wrapping it).</li>
     *   <li>There is at least one unclaimed unit ({@link #hasUnclaimedFill()}).</li>
     * </ol>
     */
    public boolean isFlippable() {
        return isBuyOrder() && isFilled() && hasUnclaimedFill();
    }

    /**
     * {@code true} when the order has filled volume not yet retrieved AND is currently
     * rendered on the Orders page — off-screen orders cannot be clicked from the UI.
     */
    public boolean isClaimable() {
        return isVisible() && hasUnclaimedFill();
    }

    /** {@code true} when some action — fill, claim, or cancellation — could still happen to this order. */
    public boolean isActionable() {
        return status instanceof OrderStatus.Actionable;
    }

    /** {@code true} when this order is fully resolved with the player — nothing further can happen to it. */
    public boolean isTerminal() {
        return status instanceof OrderStatus.Terminal;
    }

    /**
     * {@code true} when clicking this order opens the Order Options screen.
     */
    public boolean canOpenOptions() {
        return isCancellable() || isFlippable();
    }

    /**
     * Whether {@code observed} — a screen-confirmed fill reading — is a value this order's
     * {@link #progress()} could legally have advanced (or settled) to.
     */
    public boolean canHaveAdvancedTo(@NotNull UnitCount observed) {
        boolean notRegressed = progress.canAdvanceTo(observed);
        boolean frozenRespected = status.hasUnfilledRemainder()
                || !progress.isConfirmed()
                || observed.contains(progress.filled().amount())
                || observed.amount() <= progress.filled().max();

        return notRegressed && frozenRespected;
    }

    /**
     * {@code true} when {@code other} represents the same economic order identity
     * (product, side, original volume, matching price, and mutually compatible attribution).
     */
    public boolean isEquivalentTo(@NotNull Order other) {
        return productId.equals(other.productId)
                && side == other.side
                && originalAmount == other.originalAmount
                && price.matches(other.price)
                && (attribution.compatibleWith(other.attribution)
                || other.attribution.compatibleWith(attribution));
    }

    /**
     * {@code true} when every persisted field except {@code id} and {@code lastUpdatedAt}
     * matches {@code other}.
     */
    public boolean hasSameStateAs(@NotNull Order other) {
        return productId.equals(other.productId)
                && side == other.side
                && originalAmount == other.originalAmount
                && slotPosition.equals(other.slotPosition)
                && progress.equals(other.progress)
                && status.equals(other.status)
                && price.equals(other.price)
                && attribution.equals(other.attribution)
                && placedAt == other.placedAt
                && Objects.equals(expiresAt, other.expiresAt);
    }

    // ── Market position ───────────────────────────────────────────────────────

    /**
     * Queries the live market to build a context for the given order.
     *
     * <p>Operates entirely through {@link BazaarDataQuery}, keeping this context
     * decoupled from the book's internal layered structure. Performs the position
     * and order-count lookups exactly once; call {@link PricingPosition.PositionContext#classify(boolean)} on the
     * result as many times as needed at no further cost.
     *
     * @param userOrders snapshot of the player's tracked orders
     *
     * @return the raw market context, or empty if the product has no book data
     */
    public @NotNull Optional<PricingPosition.PositionContext> positionContext(@NotNull List<Order> userOrders) {
        if (!hasKnownPrice()) return Optional.empty();

        var transaction = TransactionType.of(this.side(), TransactionType.Method.ORDER);

        var bookOpt = BazaarDataQuery.product(this.productId());
        if (bookOpt.isEmpty()) return Optional.empty();

        var standing = bookOpt.get().side(transaction).standingOf(this.pricePerItem());
        if (standing.levelsAhead() > 0) {
            return Optional.of(PricingPosition.PositionContext.outbid(standing.levelsAhead()));
        }

        var atPrice = standing.atPrice();
        if (atPrice == null) return Optional.empty();

        var own = openOccupancyAt(userOrders, this.productId(), this.side(), this.pricePerItem());

        return Optional.of(new PricingPosition.PositionContext(0, atPrice.occupancy(), own, this.occupancy()));
    }

    /**
     * Evaluates the competitive standing of a tracked order against the current market
     * under {@link PriceLevel#ownershipBasis()}.
     * Intended for <b>status display only</b> — not for price calculation.
     *
     * @param userOrders caller-supplied snapshot of all tracked orders;
     *                   used to sum self-owned occupancy at this price level
     * @param selfOutbid when {@code true}, other orders (including sibling self orders) count as
     *                   external competition; when {@code false}, all self occupancy is excluded
     *
     * @return the evaluated standing, or empty if the product has no book data
     */
    public @NotNull Optional<PricingPosition> position(@NotNull List<Order> userOrders, boolean selfOutbid) {
        return positionContext(userOrders).map(ctx -> ctx.classify(selfOutbid));
    }

    // ── Mutation-returning helpers ─────────────────────────────────────────────

    /** Returns a copy with a different {@code id}. */
    public @NotNull Order withId(@NotNull UUID id) {
        return new Order(id, productId, side, price, originalAmount,
                progress, slotPosition, status, placedAt, lastUpdatedAt, attribution, expiresAt);
    }

    /**
     * Returns a copy with a refined {@code expiresAt} stamp. Does not advance
     * {@code lastUpdatedAt} — a metadata correction, not a state transition.
     */
    public @NotNull Order withExpiresAt(long timestamp) {
        return new Order(id, productId, side, price, originalAmount,
                progress, slotPosition, status,
                placedAt, lastUpdatedAt, attribution, OptionalLong.of(timestamp));
    }

    /**
     * Returns a copy with a corrected {@code placedAt}. Does not advance
     * {@code lastUpdatedAt} — a metadata correction, not a state transition,
     * matching {@link #withExpiresAt}'s own reasoning.
     */
    public @NotNull Order withPlacedAt(long placedAt) {
        return new Order(id, productId, side, price, originalAmount,
                progress, slotPosition, status,
                placedAt, lastUpdatedAt, attribution, expiresAt);
    }

    /**
     * Returns a copy with {@code slotPosition} updated per the value of {@code slot}.
     *
     * <p>{@code lastUpdatedAt} is intentionally preserved — slot reanchoring is
     * positional bookkeeping, not a data event, and must not affect eviction logic.
     */
    public @NotNull Order reanchored(@NotNull OrderSlotPosition slot) {
        return new Order(id, productId, side, price, originalAmount,
                progress, slot, status, placedAt, lastUpdatedAt, attribution, expiresAt);
    }

    /**
     * Returns a cancelled copy, with {@code slotPosition} moved to
     * {@link OrderSlotPosition.Terminal}.
     *
     * @throws IllegalStateException if the order is already {@link OrderStatus.Terminal} —
     *         a {@code Cancelled} or {@code Claimed} order has nothing left to cancel. An
     *         {@link OrderStatus.Expired} order is still cancellable: that is how the
     *         player recovers its unfilled escrow via Options.
     */
    public @NotNull Order cancelled(@NotNull BazaarDataOrigin origin) throws IllegalStateException {
        requireActionable("cancel");
        return toTerminal(progress, new OrderStatus.Cancelled(origin.timestamp()), origin);
    }

    /**
     * Returns a copy transitioned to {@link OrderStatus.Expired}, wrapping the order's
     * current {@link OrderStatus.FillState} — {@code Set}, {@code Partial}, or
     * {@code Filled}. No-ops (returning {@code this}) if the order is already
     * {@link OrderStatus.Expired}, preserving its original {@code expiredAt}.
     *
     * @throws IllegalStateException if the order is already {@link OrderStatus.Terminal}
     */
    public @NotNull Order expired(@NotNull BazaarDataOrigin origin) throws IllegalStateException {
        if (status instanceof OrderStatus.Expired) return this;

        var previous = status.fillState().orElseThrow(() -> new IllegalStateException("Cannot expire an order that isn't currently on the market: " + describe()));
        return withState(progress, slotPosition, new OrderStatus.Expired(origin.timestamp(), previous), origin);
    }

    /**
     * Returns a copy with {@code amount} confirmed units added to {@link #progress()}, clamped to
     * {@code originalAmount}, and its status advanced to match via {@link OrderStatus#reconciledWith}.
     *
     * @throws IllegalStateException if the order is already {@link OrderStatus.Terminal}
     */
    public @NotNull Order withConfirmedFill(int amount, @NotNull BazaarDataOrigin origin) throws IllegalStateException {
        requireActionable("fill");
        return amount <= 0 ? this : applyProgress(progress.withChatFill(amount, originalAmount), origin);
    }

    /**
     * Returns a copy with {@code amount} estimated units added to {@link #progress()}, clamped to
     * {@code originalAmount}, and its status advanced to match via {@link OrderStatus#reconciledWith}.
     *
     * @throws IllegalStateException if the order is already {@link OrderStatus.Terminal}
     */
    public @NotNull Order withEstimatedFill(int amount, @NotNull BazaarDataOrigin origin) throws IllegalStateException {
        requireActionable("fill");
        return amount <= 0 ? this : applyProgress(progress.withPredictedFill(amount, originalAmount), origin);
    }

    /**
     * Promotes an estimated fill to confirmed exact at its current {@code filledAmount()}.
     *
     * @throws IllegalStateException if the order is already {@link OrderStatus.Terminal}
     */
    public @NotNull Order confirmFill(@NotNull BazaarDataOrigin origin) throws IllegalStateException {
        requireActionable("confirm fill on");
        return progress.isConfirmed() ? this : applyProgress(progress.confirmPredicted(), origin);
    }

    /**
     * Returns a copy with {@code amount} added to claimed units, converging truncated fill or
     * claim bounds via {@link OrderProgress#withChatClaim(int, boolean, int)}.
     *
     * <p>Once {@link OrderStatus#hasUnfilledRemainder()} is {@code false} and every filled unit
     * has been claimed, the status becomes terminal {@link OrderStatus.Claimed} and
     * {@code slotPosition} moves to {@link OrderSlotPosition.Terminal}.
     *
     * @throws IllegalStateException    if the order is already {@link OrderStatus.Terminal}
     * @throws IllegalArgumentException if {@code amount} is negative
     */
    public @NotNull Order withClaim(int amount, @NotNull BazaarDataOrigin origin) {
        return withClaim(amount, true, origin);
    }

    public @NotNull Order withClaim(int amount, boolean drainedAll, @NotNull BazaarDataOrigin origin) {
        requireActionable("claim");
        if (amount < 0) {
            throw new IllegalArgumentException("Claim amount must be non-negative: " + amount);
        }

        OrderProgress nextProgress = progress.withChatClaim(amount, drainedAll, originalAmount);
        boolean fullyResolved = !status.hasUnfilledRemainder() && nextProgress.isFullyClaimed();
        return fullyResolved
                ? toTerminal(nextProgress, new OrderStatus.Claimed(origin.timestamp()), origin)
                : withState(nextProgress, slotPosition, status, origin);
    }

    private void requireActionable(@NotNull String verb) {
        if (!(status instanceof OrderStatus.Actionable)) {
            throw new IllegalStateException("Cannot " + verb + " an order that's already terminal: " + describe());
        }
    }

    private @NotNull Order applyProgress(@NotNull OrderProgress nextProgress, @NotNull BazaarDataOrigin origin) {
        if (nextProgress.equals(progress)) return this;
        OrderStatus nextStatus = status.reconciledWith(progress, nextProgress, originalAmount, hasExpired(), origin.timestamp());
        return withState(nextProgress, slotPosition, nextStatus, origin);
    }

    private @NotNull Order toTerminal(@NotNull OrderProgress nextProgress, @NotNull OrderStatus.Terminal terminalStatus, @NotNull BazaarDataOrigin origin) {
        return withState(nextProgress, OrderSlotPosition.Terminal.INSTANCE, terminalStatus, origin);
    }

    private @NotNull Order withState(
            @NotNull OrderProgress nextProgress,
            @NotNull OrderSlotPosition nextSlot,
            @NotNull OrderStatus nextStatus,
            @NotNull BazaarDataOrigin origin) {
        return new Order(id, productId, side, price, originalAmount,
                nextProgress, nextSlot, nextStatus, placedAt, origin.timestamp(), attribution, expiresAt);
    }

    // ── Display ───────────────────────────────────────────────────────────────

    public @NotNull String shortId() {
        return id().toString().substring(0, 6);
    }

    @Override
    public @NotNull Object debugHeader() {
        return "#%s %s %s @%s".formatted(
                shortId(),
                productId(),
                side(),
                price().describe()
        );
    }

    @Override
    public void writeDebug(@NotNull DebugBuilder out) {
        out.field("fill", "%s/%dx (claimed=%d, unclaimed=%d)".formatted(
                progress().describe(),
                originalAmount(),
                claimedAmount(),
                unclaimedFilled()
        ));
        out.field("slot", slotPosition().token());
        out.field("attrib", attribution().token());
        out.field("status", status().describe());
        expiresAt().ifPresent(expiresAtMs -> out.field("expires", TimeUtil.formatLocalTime(expiresAtMs)));
    }

    @Override
    public @NotNull String describe() {
        return "#%s %s %s %s/%dx@%s %s %s | %s".formatted(
                shortId(),
                productId(), side(), progress().describe(), originalAmount(),
                price().describe(), slotPosition().describe(), attribution().describe(),
                status().describe());
    }
}
