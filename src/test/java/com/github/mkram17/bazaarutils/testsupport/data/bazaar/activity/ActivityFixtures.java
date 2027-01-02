package com.github.mkram17.bazaarutils.testsupport.data.bazaar.activity;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/** Fluent builders and factory helpers for {@code BazaarActivityRecord} test fixtures. */
public final class ActivityFixtures {
    private ActivityFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────────

    public static @NotNull BuyOrderBuilder buyOrder(@NotNull String productId) {
        return new BuyOrderBuilder(productId);
    }

    public static @NotNull SellOfferBuilder sellOffer(@NotNull String productId) {
        return new SellOfferBuilder(productId);
    }

    public static @NotNull FlipSellBuilder flipSell(
            @NotNull String productId,
            @NotNull UUID sourceOrderId,
            @NotNull PriceInfo sourcePrice
    ) {
        return new FlipSellBuilder(productId, new BazaarActivityRecord.FlipOrigin(sourceOrderId, sourcePrice));
    }

    public static @NotNull BazaarActivityRecord.InstantBuy instantBuy(
            @NotNull String productId,
            double totalCoins,
            int volume,
            long executedAt
    ) {
        return new BazaarActivityRecord.InstantBuy(UUID.randomUUID(), productId, totalCoins, volume, executedAt);
    }

    public static @NotNull BazaarActivityRecord.InstantBuy instantBuy(
            @NotNull UUID id,
            @NotNull String productId,
            double totalCoins,
            int volume,
            long executedAt
    ) {
        return new BazaarActivityRecord.InstantBuy(id, productId, totalCoins, volume, executedAt);
    }

    public static @NotNull BazaarActivityRecord.InstantSell instantSell(
            @NotNull String productId,
            double netCoins,
            @NotNull TaxRate taxRate,
            int volume,
            long executedAt
    ) {
        return new BazaarActivityRecord.InstantSell(UUID.randomUUID(), productId, netCoins, taxRate, volume, executedAt);
    }

    public static @NotNull BazaarActivityRecord.InstantSell instantSell(
            @NotNull UUID id,
            @NotNull String productId,
            double netCoins,
            @NotNull TaxRate taxRate,
            int volume,
            long executedAt
    ) {
        return new BazaarActivityRecord.InstantSell(id, productId, netCoins, taxRate, volume, executedAt);
    }

    // ── Builders ──────────────────────────────────────────────────────────────

    /** Shared fluent builder base for {@link BazaarActivityRecord.OrderExecution}-backed activity records in tests. */
    public abstract sealed static class OrderActivityBuilder<SELF extends OrderActivityBuilder<SELF>>
            permits BuyOrderBuilder, SellOfferBuilder, FlipSellBuilder {
        final @NotNull String productId;

        @NotNull UUID id = UUID.randomUUID();
        private @NotNull PriceInfo price = PriceInfo.exact(10.0);
        private int originalAmount = 100;
        private int filledAmount;
        private int claimedAmount;
        private long placedAt;
        private @Nullable Long lastUpdatedAt;
        private @NotNull OrderStatus status = OrderStatus.Set.INSTANCE;
        private @NotNull OrderAttribution attribution = OrderAttribution.Self.INSTANCE;

        private OrderActivityBuilder(@NotNull String productId) {
            this.productId = productId;
        }

        @SuppressWarnings("unchecked")
        private @NotNull SELF self() {
            return (SELF) this;
        }

        public @NotNull SELF id(@NotNull UUID id) {
            this.id = id;
            return self();
        }

        public @NotNull SELF price(double pricePerItem) {
            this.price = PriceInfo.exact(pricePerItem);
            return self();
        }

        public @NotNull SELF price(@NotNull PriceInfo price) {
            this.price = price;
            return self();
        }

        public @NotNull SELF unknownPrice() {
            this.price = PriceInfo.Unknown.INSTANCE;
            return self();
        }

        public @NotNull SELF amount(int originalAmount) {
            this.originalAmount = originalAmount;
            return self();
        }

        public @NotNull SELF filled(int filledAmount) {
            this.filledAmount = filledAmount;
            return self();
        }

        public @NotNull SELF claimed(int claimedAmount) {
            this.claimedAmount = claimedAmount;
            return self();
        }

        public @NotNull SELF placedAt(long placedAt) {
            this.placedAt = placedAt;
            return self();
        }

        public @NotNull SELF lastUpdatedAt(long lastUpdatedAt) {
            this.lastUpdatedAt = lastUpdatedAt;
            return self();
        }

        public @NotNull SELF status(@NotNull OrderStatus status) {
            this.status = status;
            return self();
        }

        public @NotNull SELF attribution(@NotNull OrderAttribution attribution) {
            this.attribution = attribution;
            return self();
        }

        public @NotNull SELF selfInCoop() {
            return attribution(OrderAttribution.SelfInCoop.INSTANCE);
        }

        public @NotNull SELF coopPeer(@NotNull String username) {
            return attribution(OrderAttribution.CoopPeer.of(username));
        }

        public @NotNull BazaarActivityRecord.OrderExecution buildExecution() {
            long resolvedUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : placedAt;
            return new BazaarActivityRecord.OrderExecution(
                    price,
                    originalAmount,
                    filledAmount,
                    claimedAmount,
                    placedAt,
                    resolvedUpdatedAt,
                    status,
                    attribution
            );
        }
    }

    /** Type-locked builder for {@link BazaarActivityRecord.BuyOrderActivity}. */
    public static final class BuyOrderBuilder extends OrderActivityBuilder<BuyOrderBuilder> {
        private int flippedAmount;

        private BuyOrderBuilder(@NotNull String productId) {
            super(productId);
        }

        public @NotNull BuyOrderBuilder flipped(int flippedAmount) {
            this.flippedAmount = flippedAmount;
            return this;
        }

        public @NotNull BazaarActivityRecord.BuyOrderActivity buildBuy() {
            return new BazaarActivityRecord.BuyOrderActivity(id, productId, buildExecution(), flippedAmount);
        }
    }

    /** Type-locked builder for {@link BazaarActivityRecord.SellOfferActivity}. */
    public static final class SellOfferBuilder extends OrderActivityBuilder<SellOfferBuilder> {
        private SellOfferBuilder(@NotNull String productId) {
            super(productId);
        }

        public @NotNull BazaarActivityRecord.SellOfferActivity buildSell() {
            return new BazaarActivityRecord.SellOfferActivity(id, productId, buildExecution());
        }
    }

    /** Type-locked builder for {@link BazaarActivityRecord.FlipSellActivity}. */
    public static final class FlipSellBuilder extends OrderActivityBuilder<FlipSellBuilder> {
        private final @NotNull BazaarActivityRecord.FlipOrigin origin;

        private FlipSellBuilder(@NotNull String productId, @NotNull BazaarActivityRecord.FlipOrigin origin) {
            super(productId);
            this.origin = origin;
        }

        public @NotNull BazaarActivityRecord.FlipSellActivity buildFlip() {
            return new BazaarActivityRecord.FlipSellActivity(id, productId, buildExecution(), origin);
        }
    }
}
