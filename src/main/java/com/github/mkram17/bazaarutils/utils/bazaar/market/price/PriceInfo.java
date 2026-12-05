package com.github.mkram17.bazaarutils.utils.bazaar.market.price;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * A per-unit Bazaar price reading paired with its provenance precision — either
 * {@link Exact} (read directly from an item stack, confirmation screen, or sign input;
 * zero tolerance) or {@link Implied} (back-calculated from a displayed notional total or
 * a directly displayed per-unit chat price, such as claim messages, which Hypixel formats
 * and rounds to whole coins at or above {@link #FOLDING_THRESHOLD}).
 *
 * <p>Also serves as the static entry point for Hypixel's placement price bounds
 * ({@link #MINIMUM_PRICE}, {@link #minimumBid}, {@link #maximumAsk}) and live market
 * queries routed through {@link BazaarDataQuery}.
 */
public sealed interface PriceInfo extends Describable permits PriceInfo.Exact, PriceInfo.Implied, PriceInfo.Unknown {
    /** Absolute game floor — {@code 0.0} is never a valid Bazaar order price. */
    double MINIMUM_PRICE = 0.1;

    /** Hypixel rejects buy bids below {@code best × MIN_BID_RATIO}. */
    double MIN_BID_RATIO = 2.0 / 3.0;

    /** Hypixel rejects sell asks above {@code best × MAX_ASK_RATIO}. */
    double MAX_ASK_RATIO = 3.0 / 2.0;

    /** Maximum coin error rounding a total to the nearest whole coin can introduce. Per-unit bound is {@code COIN_EPSILON / volume}. */
    double COIN_EPSILON = 0.5;

    /** Notional order value at or above which Hypixel rounds displayed coin totals to whole coins. */
    double FOLDING_THRESHOLD = 10_000.0;

    Codec<PriceInfo> CODEC = Codec.STRING.partialDispatch(
            "type",
            price -> DataResult.success(switch (price) {
                case Exact ignored -> "exact";
                case Implied ignored -> "implied";
                case Unknown ignored -> "unknown";
            }),
            type -> switch (type) {
                case "exact" -> DataResult.success(Exact.CODEC);
                case "implied" -> DataResult.success(Implied.CODEC);
                case "unknown" -> DataResult.success(Unknown.CODEC);
                default -> DataResult.error(() -> "Unknown PriceInfo type: " + type);
            }
    );

    /** Per-unit price in coins. Only valid when this is not {@link Unknown}. */
    double pricePerItem();

    /** Per-unit tolerance band ({@code 0.0} for {@link Exact} and below-fold {@link Implied}). */
    double tolerance();

    /** {@code true} when {@link #tolerance()} is zero — this reading's price is exact. */
    default boolean isExact() {
        return tolerance() == 0.0;
    }

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Exact(double price) -> Describable.formatPrice(price);
            case Implied(double price, int ignored) -> Describable.formatPrice(price) + (isExact() ? "" : "~");
            case Unknown ignored -> "<unknown>";
        };
    }

    /**
     * Exact decimal price reading — zero tolerance. Used for item-stack {@code Price per unit:}
     * lines, confirmation screens, and direct sign input.
     */
    record Exact(double pricePerItem) implements PriceInfo {
        static final MapCodec<Exact> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.DOUBLE.fieldOf("price").forGetter(Exact::pricePerItem))
                        .apply(instance, Exact::new));

        public Exact {
            if (!Double.isFinite(pricePerItem) || pricePerItem < 0.0) {
                throw new IllegalArgumentException("Exact price must be finite and non-negative: " + pricePerItem);
            }
        }

        @Override
        public double tolerance() {
            return 0.0;
        }

        @Override
        public boolean isExact() {
            return true;
        }
    }

    /**
     * Per-unit price back-calculated from a displayed total across {@code volume} units
     * (chat order totals, Instant Sell / Sell Sacks lore). Tolerance is zero when the
     * notional total sits safely below {@link #FOLDING_THRESHOLD}; otherwise
     * {@code COIN_EPSILON / volume}.
     */
    record Implied(double pricePerItem, int volume) implements PriceInfo {
        static final MapCodec<Implied> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(
                        Codec.DOUBLE.fieldOf("price").forGetter(Implied::pricePerItem),
                        Codec.INT.fieldOf("volume").forGetter(Implied::volume)
                ).apply(instance, Implied::new));

        public Implied {
            if (!Double.isFinite(pricePerItem) || pricePerItem < 0.0) {
                throw new IllegalArgumentException("Implied price must be finite and non-negative: " + pricePerItem);
            }
        }

        @Override
        public double tolerance() {
            return computeTolerance(pricePerItem, volume);
        }
    }

    /**
     * Absent price reading — used when a filled order was synthesized from a price-less
     * chat notification before the order has been observed on the Orders screen.
     */
    record Unknown() implements PriceInfo {
        public static final Unknown INSTANCE = new Unknown();
        static final MapCodec<Unknown> CODEC = MapCodec.unit(INSTANCE);

        @Override
        public double pricePerItem() {
            throw new UnsupportedOperationException("Unknown price has no per-unit price");
        }

        @Override
        public double tolerance() {
            return Double.POSITIVE_INFINITY;
        }

        @Override
        public boolean isExact() {
            return false;
        }
    }

    /** Returns an {@link Exact} reading truncated to one decimal place. */
    static Exact exact(double pricePerItem) {
        if (!Double.isFinite(pricePerItem) || pricePerItem < 0.0) {
            throw new IllegalArgumentException("Price must be finite and non-negative: " + pricePerItem);
        }
        return new Exact(truncateNum(pricePerItem));
    }

    /** Returns an {@link Implied} reading truncated to one decimal place. */
    static Implied implied(double pricePerItem, int volume) {
        if (!Double.isFinite(pricePerItem) || pricePerItem < 0.0) {
            throw new IllegalArgumentException("Price must be finite and non-negative: " + pricePerItem);
        }
        return new Implied(truncateNum(pricePerItem), volume);
    }

    /**
     * Returns an {@link Implied} reading for a directly displayed per-unit price (e.g., claim
     * chat messages), which Hypixel formats as a single coin value — exact below
     * {@link #FOLDING_THRESHOLD} and rounded to whole coins (undivided {@link #COIN_EPSILON})
     * at or above it.
     */
    static Implied displayed(double pricePerItem) {
        return implied(pricePerItem, 1);
    }

    /** Returns an {@link Exact} or {@link Implied} reading depending on {@code exact}. */
    static PriceInfo of(double pricePerItem, int volume, boolean exact) {
        return exact ? exact(pricePerItem) : implied(pricePerItem, volume);
    }

    /**
     * Computes the per-unit tolerance for a total-derived price and volume. Zero when
     * safely below {@link #FOLDING_THRESHOLD} (accounting for the rounding cliff where
     * a total just above {@code 10,000} rounds down below {@code 10,000}); otherwise
     * {@link #COIN_EPSILON} divided across {@code volume}. A non-positive price or volume
     * is treated as maximally uncertain — the full, undivided {@code COIN_EPSILON}.
     */
    static double computeTolerance(double price, int volume) {
        if (!Double.isFinite(price) || volume <= 0 || price <= 0.0) return COIN_EPSILON;
        if (price * volume + COIN_EPSILON < FOLDING_THRESHOLD) return 0.0;

        return COIN_EPSILON / volume;
    }

    /**
     * Symmetric comparison against another {@link PriceInfo}: exact IEEE equality when both
     * sides are exact, or combined tolerance bands plus symmetric ULP guard otherwise.
     * Returns {@code false} if either side is {@link Unknown}.
     */
    default boolean matches(@NotNull PriceInfo other) {
        if (this instanceof Unknown || other instanceof Unknown) return false;

        if (this.isExact() && other.isExact()) {
            return Double.compare(this.pricePerItem(), other.pricePerItem()) == 0;
        }

        double combined = this.tolerance() + other.tolerance()
                + Math.max(Math.ulp(this.pricePerItem()), Math.ulp(other.pricePerItem()));

        return Util.genericIsSimilarValue(this.pricePerItem(), other.pricePerItem(), combined);
    }

    /** Compares against an exact scalar price. Returns {@code false} for {@link Unknown}. */
    default boolean matches(double exactPrice) {
        if (this instanceof Unknown) return false;

        if (this.isExact()) {
            return Double.compare(this.pricePerItem(), exactPrice) == 0;
        }

        double combined = this.tolerance() + Math.max(Math.ulp(this.pricePerItem()), Math.ulp(exactPrice));

        return Util.genericIsSimilarValue(this.pricePerItem(), exactPrice, combined);
    }

    // ── Hypixel 0.1-coin tick invariant & placement bounds ──────────────────

    /** Rounds {@code num} to Hypixel's 0.1-coin Bazaar price tick using half-up scaling. */
    static double truncateNum(double num) {
        return BigDecimal.valueOf(num)
                .setScale(1, RoundingMode.HALF_UP)
                .doubleValue();
    }

    /**
     * Returns {@code true} when {@code price} conforms to Hypixel's Bazaar price invariant:
     * finite, at least {@link #MINIMUM_PRICE}, and aligned to a 0.1-coin tick within {@code 1e-4}.
     *
     * <p>Any recovered price with sub-tick precision usually indicates a misconfigured
     * {@code userBazaarTax} or an unresolvable k/M-truncated value from Hypixel.
     */
    static boolean isValidHypixelPrice(double price) {
        return Double.isFinite(price)
                && price >= MINIMUM_PRICE
                && Math.abs(price * 10.0 - Math.round(price * 10.0)) < 1e-4;
    }

    /** The lowest buy-order price Hypixel will accept given the current best bid. */
    static double minimumBid(double market) {
        if (!Double.isFinite(market) || market <= 0.0) return MINIMUM_PRICE;

        double floored = BigDecimal.valueOf(market)
                .multiply(BigDecimal.valueOf(2))
                .divide(BigDecimal.valueOf(3), 1, RoundingMode.CEILING)
                .doubleValue();

        return Math.max(MINIMUM_PRICE, floored);
    }

    /** The highest sell-offer price Hypixel will accept given the current best ask. */
    static double maximumAsk(double market) {
        if (!Double.isFinite(market) || market <= 0.0) return MINIMUM_PRICE;

        double ceiled = BigDecimal.valueOf(market)
                .multiply(BigDecimal.valueOf(3))
                .divide(BigDecimal.valueOf(2), 1, RoundingMode.FLOOR)
                .doubleValue();

        return Math.max(MINIMUM_PRICE, ceiled);
    }

    // ── Live market query facade ─────────────────────────────────────────────

    /**
     * Returns the top-of-book price for {@code productId} on this side, or
     * empty if no tradable data exists.
     */
    static @NotNull OptionalDouble marketPrice(@Nullable String productId, @NotNull TransactionType transaction) {
        return BazaarDataQuery.product(productId)
                .map(book -> book.side(transaction).bestPrice())
                .orElseGet(OptionalDouble::empty);
    }

    /**
     * Returns the open order count at {@code pricePerUnit}, or empty if
     * the level is absent or carries no live volume.
     */
    static @NotNull OptionalInt orderCount(@Nullable String productId, @NotNull TransactionType transaction, double pricePerUnit) {
        return BazaarDataQuery.product(productId)
                .flatMap(book -> book.side(transaction).at(pricePerUnit))
                .map(level -> OptionalInt.of(level.orderCount()))
                .orElseGet(OptionalInt::empty);
    }

    /**
     * Returns the total volume at {@code pricePerUnit}, or empty if the
     * level is absent or carries no live volume.
     */
    static @NotNull OptionalLong totalVolume(@Nullable String productId, @NotNull TransactionType transaction, double pricePerUnit) {
        return BazaarDataQuery.product(productId)
                .flatMap(book -> book.side(transaction).at(pricePerUnit))
                .map(level -> OptionalLong.of(level.totalVolume()))
                .orElseGet(OptionalLong::empty);
    }

    /**
     * Calculates the price required to achieve this position relative to
     * the current top of book.
     *
     * @see PricingPosition#adjust(double, TransactionType)
     */
    static OptionalDouble priceForPosition(@Nullable String productId, @NotNull TransactionType transaction, @NotNull PricingPosition position) {
        OptionalDouble marketOpt = marketPrice(productId, transaction);
        if (marketOpt.isEmpty()) return OptionalDouble.empty();

        return OptionalDouble.of(position.adjust(marketOpt.getAsDouble(), transaction));
    }

    /**
     * Self-outbid-aware variant of {@link #priceForPosition(String, TransactionType, PricingPosition)}.
     */
    static OptionalDouble priceForPosition(@NotNull String productId, @NotNull TransactionType transaction, @NotNull PricingPosition position, @NotNull List<Order> userOrders, boolean selfOutbid) {
        var bestOpt = BazaarDataQuery.product(productId)
                .flatMap(book -> book.side(transaction).best());
        if (bestOpt.isEmpty()) return OptionalDouble.empty();

        var best = bestOpt.get();
        double market = best.pricePerUnit();

        if (!selfOutbid && position == PricingPosition.COMPETITIVE && transaction.isOrder()) {
            long selfOrderCount = userOrders.stream()
                    .filter(Order.forProduct(productId, transaction.getSide()))
                    .filter(Order::isOpen)
                    .filter(Order.forExactPrice(market))
                    .count();

            if (selfOrderCount > 0 && selfOrderCount >= best.orderCount()) {
                return OptionalDouble.of(market);
            }
        }

        return OptionalDouble.of(position.adjust(market, transaction));
    }

    /**
     * Evaluates the competitive standing of a specific price against the current book.
     */
    static Optional<PricingPosition> position(@Nullable String productId, @NotNull TransactionType transaction, double pricePerUnit) {
        return BazaarDataQuery.product(productId).map(book -> {
            var standing = book.side(transaction).standingOf(pricePerUnit);
            if (standing.levelsAhead() > 0) return PricingPosition.OUTBID;

            var atPrice = standing.atPrice();
            if (atPrice == null) return PricingPosition.COMPETITIVE;

            return PricingPosition.of(standing.levelsAhead(), atPrice.orderCount(), 0, true);
        });
    }
}
