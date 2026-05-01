package com.github.mkram17.bazaarutils.utils.bazaar.market.price;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataQuery;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.utils.Describable;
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
import java.util.function.DoublePredicate;

/**
 * A per-unit Bazaar price reading paired with its provenance precision — either
 * {@link Exact} (zero tolerance: item stack, confirmation screen, sign input, or uniquely
 * inverted from Hypixel chat) or {@link Implied} (carrying a closed {@code [minPrice, maxPrice]}
 * interval derived from a {@code HALF_EVEN}-formatted Hypixel total, displayed per-unit price
 * at or above {@link #FOLDING_THRESHOLD}, or multi-level book walk).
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

    /** Inclusive lower bound on the true 0.1-coin price tick. Only valid when this is not {@link Unknown}. */
    double minPrice();

    /** Inclusive upper bound on the true 0.1-coin price tick. Only valid when this is not {@link Unknown}. */
    double maxPrice();

    /** Per-unit tolerance band ({@code 0.0} for {@link Exact} and zero-width {@link Implied}). */
    double tolerance();

    /** {@code true} when {@link #tolerance()} is zero — this reading's price is exact. */
    default boolean isExact() {
        return tolerance() == 0.0;
    }

    @Override
    default @NotNull String describe() {
        return switch (this) {
            case Exact(double price) -> Describable.formatPrice(price);
            case Implied implied -> Describable.formatPrice(implied.pricePerItem()) + (implied.isExact() ? "" : "~");
            case Unknown ignored -> "<unknown>";
        };
    }

    /**
     * Exact decimal price reading — zero tolerance. Used for item-stack {@code Price per unit:}
     * lines, confirmation screens, direct sign input, and uniquely inverted chat totals.
     */
    record Exact(double pricePerItem) implements PriceInfo {
        static final MapCodec<Exact> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(Codec.DOUBLE.fieldOf("price").forGetter(Exact::pricePerItem))
                        .apply(instance, Exact::new));

        public Exact {
            requireNonNegative(pricePerItem, "Exact price");
        }

        @Override
        public double minPrice() {
            return pricePerItem;
        }

        @Override
        public double maxPrice() {
            return pricePerItem;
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
     * Per-unit price carrying a closed interval {@code [minPrice, maxPrice]} of valid prices
     * across {@code volume} units (inverted from Hypixel {@code HALF_EVEN} chat totals/unit prices
     * or symmetric tolerance from multi-level book walks like Instant Sell / Sell Sacks).
     */
    record Implied(double pricePerItem, int volume, double minPrice, double maxPrice) implements PriceInfo {
        static final MapCodec<Implied> CODEC = RecordCodecBuilder.mapCodec(instance ->
                instance.group(
                        Codec.DOUBLE.fieldOf("price").forGetter(Implied::pricePerItem),
                        Codec.INT.fieldOf("volume").forGetter(Implied::volume),
                        Codec.DOUBLE.optionalFieldOf("minPrice").forGetter(i -> Optional.of(i.minPrice())),
                        Codec.DOUBLE.optionalFieldOf("maxPrice").forGetter(i -> Optional.of(i.maxPrice()))
                ).apply(instance, (price, volume, minOpt, maxOpt) ->
                        (minOpt.isPresent() && maxOpt.isPresent())
                                ? new Implied(price, volume, minOpt.get(), maxOpt.get())
                                : symmetric(price, volume)));

        public Implied {
            requireNonNegative(pricePerItem, "Implied price");
            requireNonNegative(minPrice, "Implied minPrice");
            requireNonNegative(maxPrice, "Implied maxPrice");
            if (minPrice > pricePerItem || pricePerItem > maxPrice) {
                throw new IllegalArgumentException("Implied bounds must contain price: price=%s [%s, %s]"
                        .formatted(pricePerItem, minPrice, maxPrice));
            }
        }

        static Implied symmetric(double pricePerItem, int volume) {
            double tol = computeTolerance(pricePerItem, volume);
            return new Implied(pricePerItem, volume, Math.max(0.0, pricePerItem - tol), pricePerItem + tol);
        }

        @Override
        public double tolerance() {
            return Math.max(pricePerItem - minPrice, maxPrice - pricePerItem);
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
        public double minPrice() {
            throw new UnsupportedOperationException("Unknown price has no per-unit price");
        }

        @Override
        public double maxPrice() {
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

    private static double requireNonNegative(double value, String label) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(label + " must be finite and non-negative: " + value);
        }
        return value;
    }

    /** Returns an {@link Exact} reading truncated to one decimal place. */
    static Exact exact(double pricePerItem) {
        return new Exact(truncateNum(requireNonNegative(pricePerItem, "Price")));
    }

    /** Returns an {@link Implied} reading truncated to one decimal place with symmetric tolerance. */
    static Implied implied(double pricePerItem, int volume) {
        return Implied.symmetric(truncateNum(requireNonNegative(pricePerItem, "Price")), volume);
    }

    /**
     * Formats {@code coins} identically to Hypixel's Java {@code DecimalFormat}
     * ({@code #,##0} at or above {@link #FOLDING_THRESHOLD}, {@code #,##0.#} below it),
     * using {@link RoundingMode#HALF_EVEN} on the exact IEEE-754 binary64 value.
     */
    static double hypixelDisplay(double coins) {
        if (!Double.isFinite(coins)) return coins;

        double rounded = Math.abs(coins) >= FOLDING_THRESHOLD
                ? Math.rint(coins)
                : new BigDecimal(coins).setScale(1, RoundingMode.HALF_EVEN).doubleValue();

        return rounded == 0.0 ? 0.0 : rounded;
    }

    /**
     * Returns a {@link PriceInfo} for a directly displayed per-unit price (e.g., claim
     * chat messages), which Hypixel formats via {@link #hypixelDisplay(double)}: exact
     * below {@link #FOLDING_THRESHOLD}, and the exact {@code HALF_EVEN} neighbor interval
     * for whole-coin prices at or above it ({@code ±0.5} for even, {@code ±0.4} for odd).
     */
    static PriceInfo displayed(double pricePerItem) {
        requireNonNegative(pricePerItem, "Price");
        if (pricePerItem < FOLDING_THRESHOLD || pricePerItem != Math.rint(pricePerItem)) {
            return exact(pricePerItem);
        }

        double half = (pricePerItem % 2.0 == 0.0) ? 0.5 : 0.4;
        return new Implied(pricePerItem, 1, Math.max(FOLDING_THRESHOLD, pricePerItem - half), pricePerItem + half);
    }

    /**
     * Inverts an untaxed displayed coin total into the exact matching 0.1-coin tick
     * ({@link Exact}) when unique ({@code volume >= 10} or below the rounding fold) or a
     * tight {@link Implied} closed interval otherwise.
     */
    static Optional<PriceInfo> fromDisplayedTotal(double displayedTotal, int volume) {
        return fromDisplayedTotal(displayedTotal, volume, 0.0);
    }

    /**
     * Inverts a possibly taxed displayed coin total ({@code taxFraction} in {@code [0, 1)})
     * into an {@link Exact} price when uniquely determined ({@code volume >= 11} when taxed)
     * or a closed {@link Implied} interval otherwise. Evaluates all three binary64 tax
     * association orders so floating-point tie differences cannot cause false negatives.
     */
    static Optional<PriceInfo> fromDisplayedTotal(double displayedTotal, int volume, double taxFraction) {
        if (!Double.isFinite(displayedTotal) || displayedTotal <= 0.0
                || volume <= 0
                || !Double.isFinite(taxFraction) || taxFraction < 0.0 || taxFraction >= 1.0) {
            return Optional.empty();
        }

        double netMultiplier = 1.0 - taxFraction;
        DoublePredicate matches = taxFraction == 0.0
                ? candidate -> hypixelDisplay(volume * candidate) == displayedTotal
                : candidate -> {
                    double gross = volume * candidate;
                    return hypixelDisplay(gross * netMultiplier) == displayedTotal
                            || hypixelDisplay(gross - gross * taxFraction) == displayedTotal
                            || hypixelDisplay(volume * (candidate * netMultiplier)) == displayedTotal;
                };

        return invertLinear(displayedTotal, volume, volume * netMultiplier, 0.0, matches);
    }

    /**
     * Inverts a Hypixel {@code Order Flipped!} pre-tax total profit into an {@link Exact} sell
     * price when uniquely determined or a closed {@link Implied} interval otherwise. Supports
     * negative, zero, and partial flips.
     */
    static Optional<PriceInfo> fromDisplayedFlipProfit(
            double displayedProfit, int flipVolume, double buyPrice, int buyOriginalAmount) {
        if (!Double.isFinite(displayedProfit) || flipVolume <= 0
                || !Double.isFinite(buyPrice) || buyPrice < MINIMUM_PRICE || buyOriginalAmount <= 0) {
            return Optional.empty();
        }

        double buyCost = buyOriginalAmount * buyPrice;
        DoublePredicate matches = candidate ->
                hypixelDisplay(flipVolume * candidate - buyCost) == displayedProfit
                        || (flipVolume == buyOriginalAmount
                        && hypixelDisplay(flipVolume * (candidate - buyPrice)) == displayedProfit);

        return invertLinear(displayedProfit, flipVolume, flipVolume, buyCost, matches);
    }

    /**
     * Recovers a buy-order unit price from a Hypixel {@code Buy Order Setup!} total, falling
     * back to an {@link #implied(double, int)} reading when no 0.1-coin tick matches.
     */
    static @NotNull PriceInfo fromBuyOrderTotal(double totalCoins, int volume) {
        return fromDisplayedTotal(totalCoins, volume)
                .orElseGet(() -> implied(totalCoins / volume, volume));
    }

    /**
     * Recovers a sell-offer unit price from a Hypixel {@code Sell Offer Setup!} post-tax total,
     * returning empty when no 0.1-coin tick matches (e.g., misconfigured tax rate).
     */
    static @NotNull Optional<PriceInfo> fromSellOfferTotal(double totalCoins, int volume, double taxFraction) {
        return fromDisplayedTotal(totalCoins, volume, taxFraction);
    }

    /**
     * Recovers the sell-offer unit price from a Hypixel {@code Order Flipped!} pre-tax total
     * profit, returning {@link Unknown#INSTANCE} when the buy price is unknown or recovery
     * yields a non-positive/non-finite price.
     */
    static @NotNull PriceInfo fromFlipProfit(
            @NotNull PriceInfo buyPrice, int buyOriginalAmount, double totalProfit, int flipVolume) {
        if (buyPrice instanceof Unknown || flipVolume <= 0 || buyOriginalAmount <= 0) {
            return Unknown.INSTANCE;
        }

        if (buyPrice.isExact()) {
            var recovered = fromDisplayedFlipProfit(
                    totalProfit, flipVolume, buyPrice.pricePerItem(), buyOriginalAmount);
            if (recovered.isPresent()) return recovered.get();
        }

        double raw = (totalProfit + buyPrice.pricePerItem() * buyOriginalAmount) / flipVolume;
        if (!Double.isFinite(raw) || raw <= 0.0) {
            return Unknown.INSTANCE;
        }

        return implied(truncateNum(raw), flipVolume);
    }

    private static Optional<PriceInfo> invertLinear(
            double displayed, int volume, double denom, double offset, DoublePredicate matches) {
        if (!Double.isFinite(denom) || denom <= 0.0) return Optional.empty();

        double rawCenter = (displayed + offset) / denom;
        double halfStep = Math.abs(displayed) >= FOLDING_THRESHOLD ? COIN_EPSILON : 0.05;
        double loPrice = (displayed - halfStep + offset) / denom;
        double hiPrice = (displayed + halfStep + offset) / denom;

        if (!Double.isFinite(rawCenter) || !Double.isFinite(loPrice) || !Double.isFinite(hiPrice) || rawCenter > 1e15) {
            return Optional.empty();
        }

        long lo = Math.max(1L, (long) Math.floor(loPrice * 10.0) - 1L);
        long hi = (long) Math.ceil(hiPrice * 10.0) + 1L;
        if (hi < 1L) return Optional.empty();

        long firstTick = -1L;
        long lastTick = -1L;
        for (long tick = lo; tick <= hi; tick++) {
            if (!matches.test(tick / 10.0)) continue;
            if (firstTick < 0L) firstTick = tick;
            lastTick = tick;
        }
        if (firstTick < 0L) return Optional.empty();

        double minPrice = firstTick / 10.0;
        if (firstTick == lastTick) return Optional.of(new Exact(minPrice));

        double maxPrice = lastTick / 10.0;
        return Optional.of(new Implied(Math.clamp(truncateNum(rawCenter), minPrice, maxPrice), volume, minPrice, maxPrice));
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

    private static boolean intervalsOverlap(double minA, double maxA, double minB, double maxB) {
        double ulp = Math.max(
                Math.max(Math.ulp(minA), Math.ulp(maxA)),
                Math.max(Math.ulp(minB), Math.ulp(maxB)));
        return minA <= maxB + ulp && minB <= maxA + ulp;
    }

    /**
     * Symmetric comparison against another {@link PriceInfo}: exact IEEE equality when both
     * sides are exact, or ULP-guarded closed-interval overlap on {@code [minPrice, maxPrice]}
     * otherwise. Returns {@code false} if either side is {@link Unknown}.
     */
    default boolean matches(@NotNull PriceInfo other) {
        if (this instanceof Unknown || other instanceof Unknown) return false;

        if (this.isExact() && other.isExact()) {
            return Double.compare(this.pricePerItem(), other.pricePerItem()) == 0;
        }

        return intervalsOverlap(this.minPrice(), this.maxPrice(), other.minPrice(), other.maxPrice());
    }

    /** Compares against an exact scalar price using {@code [minPrice, maxPrice]} containment. */
    default boolean matches(double exactPrice) {
        if (this instanceof Unknown || !Double.isFinite(exactPrice)) return false;

        if (this.isExact()) {
            return Double.compare(this.pricePerItem(), exactPrice) == 0;
        }

        return intervalsOverlap(this.minPrice(), this.maxPrice(), exactPrice, exactPrice);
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
     * Self-outbid-aware variant of {@link #priceForPosition(String, TransactionType, PricingPosition)}
     * evaluated under {@link PriceLevel#ownershipBasis()}.
     */
    static OptionalDouble priceForPosition(
            @NotNull String productId, @NotNull TransactionType transaction,
            @NotNull PricingPosition position, @NotNull List<Order> userOrders, boolean selfOutbid) {
        return priceForPosition(productId, transaction, position, userOrders, selfOutbid, PriceLevel.ownershipBasis());
    }

    /**
     * Self-outbid-aware variant of {@link #priceForPosition(String, TransactionType, PricingPosition)}
     * evaluated under explicit {@code basis}.
     */
    static OptionalDouble priceForPosition(
            @NotNull String productId, @NotNull TransactionType transaction,
            @NotNull PricingPosition position, @NotNull List<Order> userOrders,
            boolean selfOutbid, @NotNull PriceLevel.Basis basis) {
        var bestOpt = BazaarDataQuery.product(productId)
                .flatMap(book -> book.side(transaction).best());
        if (bestOpt.isEmpty()) return OptionalDouble.empty();

        var best = bestOpt.get();
        double market = best.pricePerUnit();

        if (!selfOutbid && position == PricingPosition.COMPETITIVE && transaction.isOrder()) {
            var own = Order.openOccupancyAt(userOrders, productId, transaction.getSide(), market);
            var ctx = new PricingPosition.PositionContext(0, best.occupancy(), own, PriceLevel.Occupancy.EMPTY);

            if (ctx.classify(selfOutbid, basis) == PricingPosition.COMPETITIVE) {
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
            if (atPrice == null || atPrice.orderCount() <= 1) return PricingPosition.COMPETITIVE;

            return PricingPosition.MATCHED;
        });
    }
}
