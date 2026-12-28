package com.github.mkram17.bazaarutils.data.bazaar.activity;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.codecs.CodecUtils;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultInt;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateDispatchCodec;

import com.mojang.serialization.Codec;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * A single unit of recorded Bazaar player activity persisted under a profile's retention window.
 *
 * <p>Organized into two sealed families:
 * <ul>
 *   <li>{@link InstantDealActivity} — atomic, immutable instant-buy and instant-sell executions
 *       preserving exact wire coin totals (and captured {@link TaxRate} on instant sells).</li>
 *   <li>{@link OrderActivity} — tracked orders updated in-place across their lifecycle
 *       ({@link BuyOrderActivity}, {@link SellOfferActivity}, and {@link FlipSellActivity}),
 *       composing a shared {@link OrderExecution} snapshot and preserving {@link PriceInfo}
 *       precision and {@link OrderAttribution}.</li>
 * </ul>
 */
@NullMarked
@GenerateDispatchCodec
public sealed interface BazaarActivityRecord extends Describable
        permits BazaarActivityRecord.InstantDealActivity,
        BazaarActivityRecord.OrderActivity {

    Codec<BazaarActivityRecord> CODEC = BazaarActivityRecordCodec.CODEC;

    UUID id();

    String productId();

    long recordedAt();

    Kind kind();

    boolean isPersonal();

    // ── Reusable predicates ───────────────────────────────────────────────────

    static Predicate<BazaarActivityRecord> ofKind(Kind kind) {
        return record -> record.kind() == kind;
    }

    static Predicate<BazaarActivityRecord> forProduct(String productId) {
        return record -> record.productId().equals(productId);
    }

    static Predicate<BazaarActivityRecord> recordedSince(long startInclusiveMs) {
        return record -> record.recordedAt() >= startInclusiveMs;
    }

    /** Canonical discriminator keys matching {@code /bu activity list <type>} filtering. */
    enum Kind implements StringRepresentable {
        BUY_ORDER("buy_order"),
        SELL_OFFER("sell_offer"),
        FLIP("flip"),
        INSTANT_BUY("instant_buy"),
        INSTANT_SELL("instant_sell");

        public static final StringRepresentable.EnumCodec<Kind> CODEC =
                CodecUtils.stringRepresentableCodec(Kind::values);

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        public String key() {
            return key;
        }

        @Override
        public String getSerializedName() {
            return key;
        }

        public static Optional<Kind> fromKey(String raw) {
            return Optional.ofNullable(CODEC.byName(raw.trim()));
        }
    }

    // ── Composed value objects ────────────────────────────────────────────────

    /**
     * Shared lifecycle, pricing, and attribution snapshot for tracked order activities.
     *
     * <p>Centralizes amount validation, monotonicity clamping, and non-downgrading price/attribution
     * reconciliation across {@link BuyOrderActivity}, {@link SellOfferActivity}, and {@link FlipSellActivity}.
     */
    @GenerateCodec
    record OrderExecution(
            PriceInfo price,
            int originalAmount,
            int filledAmount,
            int claimedAmount,
            long placedAt,
            long lastUpdatedAt,
            OrderStatus status,
            OrderAttribution attribution
    ) {
        public OrderExecution {
            validateOrderAmounts(originalAmount, filledAmount, claimedAmount);
        }

        public static OrderExecution fromOrder(Order order) {
            return new OrderExecution(
                    order.price(),
                    order.originalAmount(),
                    order.filledAmount(),
                    order.claimedAmount(),
                    order.placedAt(),
                    order.lastUpdatedAt(),
                    order.status(),
                    order.attribution()
            );
        }

        public int unfilledAmount() {
            return originalAmount - filledAmount;
        }

        public int unclaimedFilled() {
            return filledAmount - claimedAmount;
        }

        public boolean isTerminal() {
            return status instanceof OrderStatus.Terminal;
        }

        public boolean hasKnownPrice() {
            return !(price instanceof PriceInfo.Unknown);
        }

        public boolean isPersonal() {
            return !attribution.isConfirmedPeer();
        }

        public OptionalDouble notionalCoins() {
            return hasKnownPrice()
                    ? OptionalDouble.of(price.pricePerItem() * originalAmount)
                    : OptionalDouble.empty();
        }

        public OptionalDouble filledCoins() {
            return hasKnownPrice()
                    ? OptionalDouble.of(price.pricePerItem() * filledAmount)
                    : OptionalDouble.empty();
        }

        public OrderExecution reconcileWith(Order order) {
            PriceInfo nextPrice = reconcilePrice(price, order.price());
            int nextFilled = Math.clamp(Math.max(filledAmount, order.filledAmount()), 0, originalAmount);
            int nextClaimed = Math.clamp(Math.max(claimedAmount, order.claimedAmount()), 0, nextFilled);
            long nextUpdatedAt = Math.max(lastUpdatedAt, order.lastUpdatedAt());
            OrderStatus nextStatus = order.status();
            OrderAttribution nextAttribution = attribution.reconciledWith(order.attribution());
            if (nextPrice.equals(price)
                    && nextFilled == filledAmount
                    && nextClaimed == claimedAmount
                    && nextUpdatedAt == lastUpdatedAt
                    && nextStatus.equals(status)
                    && nextAttribution.equals(attribution)) {
                return this;
            }

            return new OrderExecution(
                    nextPrice,
                    originalAmount,
                    nextFilled,
                    nextClaimed,
                    placedAt,
                    nextUpdatedAt,
                    nextStatus,
                    nextAttribution
            );
        }
    }

    /**
     * Self-contained provenance of the source buy order that funded a {@link FlipSellActivity}.
     *
     * <p>Captures the buy's {@link PriceInfo} at flip time so cost-basis attribution remains valid
     * even after the source buy order ages out of the retention window.
     */
    @GenerateCodec
    record FlipOrigin(
            UUID sourceOrderId,
            PriceInfo sourcePrice
    ) {
        public static FlipOrigin from(Order sourceBuy) {
            return new FlipOrigin(sourceBuy.id(), sourceBuy.price());
        }
    }

    // ── Instant deals ─────────────────────────────────────────────────────────

    sealed interface InstantDealActivity extends BazaarActivityRecord
            permits InstantBuy, InstantSell {

        int volume();

        long executedAt();

        double grossCoins();

        double netCoins();

        @Override
        default long recordedAt() {
            return executedAt();
        }

        @Override
        default boolean isPersonal() {
            return true;
        }

        default double effectiveUnitPrice() {
            return netCoins() / volume();
        }

        default double grossUnitPrice() {
            return grossCoins() / volume();
        }
    }

    /** Atomic instant-buy execution; Hypixel charges no tax on instant buys. */
    @GenerateCodec
    record InstantBuy(
            UUID id,
            String productId,
            double totalCoins,
            int volume,
            long executedAt
    ) implements InstantDealActivity {
        public InstantBuy {
            validateProductId(productId);
            validateNonNegativeFinite(totalCoins, "InstantBuy totalCoins");
            validatePositive(volume, "InstantBuy volume");
        }

        @Override
        public double grossCoins() {
            return totalCoins;
        }

        @Override
        public double netCoins() {
            return totalCoins;
        }

        public PriceInfo price() {
            return PriceInfo.fromBuyOrderTotal(totalCoins, volume);
        }

        @Override
        public Kind kind() {
            return Kind.INSTANT_BUY;
        }

        @Override
        public String describe() {
            return "[%s] %s %dx (total=%s, unit≈%s)".formatted(
                    kind().key(),
                    productId,
                    volume,
                    Describable.formatPrice(totalCoins),
                    Describable.formatPrice(effectiveUnitPrice())
            );
        }
    }

    /** Atomic instant-sell execution storing post-tax {@code netCoins} alongside the active {@link TaxRate}. */
    @GenerateCodec
    record InstantSell(
            UUID id,
            String productId,
            double netCoins,
            TaxRate taxRate,
            int volume,
            long executedAt
    ) implements InstantDealActivity {
        public InstantSell {
            validateProductId(productId);
            validateNonNegativeFinite(netCoins, "InstantSell netCoins");
            validatePositive(volume, "InstantSell volume");
        }

        @Override
        public double grossCoins() {
            return taxRate.reverseGross(netCoins);
        }

        public double taxPaid() {
            return grossCoins() - netCoins;
        }

        @Override
        public Kind kind() {
            return Kind.INSTANT_SELL;
        }

        @Override
        public String describe() {
            return "[%s] %s %dx (net=%s, tax=%s, unit≈%s)".formatted(
                    kind().key(),
                    productId,
                    volume,
                    Describable.formatPrice(netCoins),
                    taxRate.describe(),
                    Describable.formatPrice(effectiveUnitPrice())
            );
        }
    }

    // ── Order lifecycle records ───────────────────────────────────────────────

    sealed interface OrderActivity extends BazaarActivityRecord
            permits BuyOrderActivity, SellActivity {

        OrderExecution execution();

        OrderActivity withOrderUpdate(Order order);

        static OrderActivity fromOrder(Order order) {
            return order.side() == TransactionType.Side.BUY
                    ? BuyOrderActivity.fromOrder(order)
                    : SellOfferActivity.fromOrder(order);
        }

        default PriceInfo price() {
            return execution().price();
        }

        default int originalAmount() {
            return execution().originalAmount();
        }

        default int filledAmount() {
            return execution().filledAmount();
        }

        default int claimedAmount() {
            return execution().claimedAmount();
        }

        default long placedAt() {
            return execution().placedAt();
        }

        default long lastUpdatedAt() {
            return execution().lastUpdatedAt();
        }

        default OrderStatus status() {
            return execution().status();
        }

        default OrderAttribution attribution() {
            return execution().attribution();
        }

        @Override
        default long recordedAt() {
            return execution().placedAt();
        }

        @Override
        default boolean isPersonal() {
            return execution().isPersonal();
        }

        default int unfilledAmount() {
            return execution().unfilledAmount();
        }

        default int unclaimedFilled() {
            return execution().unclaimedFilled();
        }

        default boolean isTerminal() {
            return execution().isTerminal();
        }

        default boolean hasKnownPrice() {
            return execution().hasKnownPrice();
        }

        default OptionalDouble notionalCoins() {
            return execution().notionalCoins();
        }

        default OptionalDouble filledCoins() {
            return execution().filledCoins();
        }
    }

    sealed interface SellActivity extends OrderActivity
            permits SellOfferActivity, FlipSellActivity {

        default int returnedAmount() {
            return status() instanceof OrderStatus.Cancelled ? unfilledAmount() : 0;
        }
    }

    /**
     * Tracked buy order updated in-place across its lifecycle.
     *
     * <p>{@code execution.claimedAmount()} counts all volume claimed against this order, including
     * volume claimed directly into a flip. Use {@link #playerClaimedAmount()} for units the player
     * physically received and holds.
     */
    @GenerateCodec
    record BuyOrderActivity(
            UUID id,
            String productId,
            OrderExecution execution,
            @DefaultInt int flippedAmount
    ) implements OrderActivity {
        public BuyOrderActivity {
            validateProductId(productId);
            if (flippedAmount < 0 || flippedAmount > execution.claimedAmount()) {
                throw new IllegalArgumentException(
                        "BuyOrderActivity flippedAmount (%d) must be in [0, %d]"
                                .formatted(flippedAmount, execution.claimedAmount()));
            }
        }

        public static BuyOrderActivity fromOrder(Order order) {
            return new BuyOrderActivity(order.id(), order.productId(), OrderExecution.fromOrder(order), 0);
        }

        public int playerClaimedAmount() {
            return claimedAmount() - flippedAmount;
        }

        public OptionalDouble playerClaimedCoins() {
            return hasKnownPrice()
                    ? OptionalDouble.of(price().pricePerItem() * playerClaimedAmount())
                    : OptionalDouble.empty();
        }

        @Override
        public BuyOrderActivity withOrderUpdate(Order order) {
            OrderExecution next = execution.reconcileWith(order);
            int nextFlipped = Math.min(flippedAmount, next.claimedAmount());
            if (next == execution && nextFlipped == flippedAmount) return this;

            return new BuyOrderActivity(id, productId, next, nextFlipped);
        }

        public BuyOrderActivity withFlipClaim(Order claimedBuy) {
            OrderExecution next = execution.reconcileWith(claimedBuy);
            int newlyFlipClaimed = Math.max(0, next.claimedAmount() - execution.claimedAmount());
            int nextFlipped = Math.min(flippedAmount + newlyFlipClaimed, next.claimedAmount());
            if (next == execution && nextFlipped == flippedAmount) return this;

            return new BuyOrderActivity(id, productId, next, nextFlipped);
        }

        @Override
        public Kind kind() {
            return Kind.BUY_ORDER;
        }

        @Override
        public String describe() {
            return "[%s] %s %dx@%s filled=%d claimed=%d flipped=%d %s | %s".formatted(
                    kind().key(),
                    productId,
                    originalAmount(),
                    price().describe(),
                    filledAmount(),
                    claimedAmount(),
                    flippedAmount,
                    attribution().describe(),
                    status().describe()
            );
        }
    }

    /** Sell offer placed directly by the player (not synthesized from a flip). */
    @GenerateCodec
    record SellOfferActivity(
            UUID id,
            String productId,
            OrderExecution execution
    ) implements SellActivity {
        public SellOfferActivity {
            validateProductId(productId);
        }

        public static SellOfferActivity fromOrder(Order order) {
            return new SellOfferActivity(order.id(), order.productId(), OrderExecution.fromOrder(order));
        }

        @Override
        public SellOfferActivity withOrderUpdate(Order order) {
            OrderExecution next = execution.reconcileWith(order);
            return next == execution ? this : new SellOfferActivity(id, productId, next);
        }

        @Override
        public Kind kind() {
            return Kind.SELL_OFFER;
        }

        @Override
        public String describe() {
            return "[%s] %s %dx@%s filled=%d claimed=%d %s | %s".formatted(
                    kind().key(),
                    productId,
                    originalAmount(),
                    price().describe(),
                    filledAmount(),
                    claimedAmount(),
                    attribution().describe(),
                    status().describe()
            );
        }
    }

    /** Sell offer synthesized as the second half of an atomic flip. */
    @GenerateCodec
    record FlipSellActivity(
            UUID id,
            String productId,
            OrderExecution execution,
            FlipOrigin origin
    ) implements SellActivity {
        public FlipSellActivity {
            validateProductId(productId);
        }

        public static FlipSellActivity fromFlip(Order sourceBuy, Order flippedSell) {
            return new FlipSellActivity(
                    flippedSell.id(),
                    flippedSell.productId(),
                    OrderExecution.fromOrder(flippedSell),
                    FlipOrigin.from(sourceBuy)
            );
        }

        public OptionalDouble expectedUnitSpread() {
            PriceInfo sellPrice = price();
            PriceInfo buyPrice = origin.sourcePrice();

            return !(sellPrice instanceof PriceInfo.Unknown) && !(buyPrice instanceof PriceInfo.Unknown)
                    ? OptionalDouble.of(sellPrice.pricePerItem() - buyPrice.pricePerItem())
                    : OptionalDouble.empty();
        }

        @Override
        public FlipSellActivity withOrderUpdate(Order order) {
            OrderExecution next = execution.reconcileWith(order);
            return next == execution ? this : new FlipSellActivity(id, productId, next, origin);
        }

        @Override
        public Kind kind() {
            return Kind.FLIP;
        }

        @Override
        public String describe() {
            return "[%s] %s %dx@%s src=%s(%s) filled=%d claimed=%d %s | %s".formatted(
                    kind().key(),
                    productId,
                    originalAmount(),
                    price().describe(),
                    origin.sourceOrderId().toString().substring(0, 8),
                    origin.sourcePrice().describe(),
                    filledAmount(),
                    claimedAmount(),
                    attribution().describe(),
                    status().describe()
            );
        }
    }

    // ── Shared helpers ────────────────────────────────────────────────────────

    static PriceInfo reconcilePrice(PriceInfo existing, PriceInfo incoming) {
        if (incoming instanceof PriceInfo.Unknown) return existing;
        if (existing instanceof PriceInfo.Exact && !(incoming instanceof PriceInfo.Exact)) return existing;

        return incoming;
    }

    private static void validateProductId(String productId) {
        if (productId.isBlank()) {
            throw new IllegalArgumentException("Activity productId must not be blank");
        }
    }

    private static void validateNonNegativeFinite(double value, String label) {
        if (!Double.isFinite(value) || value < 0.0) {
            throw new IllegalArgumentException(label + " must be finite and non-negative: " + value);
        }
    }

    private static void validatePositive(int value, String label) {
        if (value <= 0) {
            throw new IllegalArgumentException(label + " must be positive: " + value);
        }
    }

    private static void validateOrderAmounts(int originalAmount, int filledAmount, int claimedAmount) {
        validatePositive(originalAmount, "OrderExecution originalAmount");
        if (filledAmount < 0 || filledAmount > originalAmount) {
            throw new IllegalArgumentException(
                    "OrderExecution filledAmount (%d) must be in [0, %d]".formatted(filledAmount, originalAmount));
        }

        if (claimedAmount < 0 || claimedAmount > filledAmount) {
            throw new IllegalArgumentException(
                    "OrderExecution claimedAmount (%d) must be in [0, %d]".formatted(claimedAmount, filledAmount));
        }
    }
}
