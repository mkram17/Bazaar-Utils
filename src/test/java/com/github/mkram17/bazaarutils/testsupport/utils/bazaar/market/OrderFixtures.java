package com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market;

import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.OptionalLong;
import java.util.UUID;

/** Fluent builders and immutable wither helpers for {@link Order} test fixtures. */
public final class OrderFixtures {
    private static final int DEFAULT_BUY_SLOT = 19;
    private static final int DEFAULT_SELL_SLOT = 10;

    private OrderFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull Builder buy(@NotNull String productId) {
        return new Builder(productId, TransactionType.Side.BUY);
    }

    public static @NotNull Builder sell(@NotNull String productId) {
        return new Builder(productId, TransactionType.Side.SELL);
    }

    public static @NotNull Builder order(@NotNull String productId, @NotNull TransactionType.Side side) {
        return new Builder(productId, side);
    }

    public static @NotNull Builder from(@NotNull Order order) {
        return order(order.productId(), order.side())
                .id(order.id())
                .price(order.price())
                .amount(order.originalAmount())
                .progress(order.progress())
                .slot(order.slotPosition())
                .status(order.status())
                .placedAt(order.placedAt())
                .lastUpdatedAt(order.lastUpdatedAt())
                .attribution(order.attribution())
                .expiresAt(order.expiresAt());
    }

    public static @NotNull Order buyOrder(@NotNull String productId, double price, int amount, long placedAt) {
        return buy(productId)
                .price(price)
                .amount(amount)
                .placedAt(placedAt)
                .build();
    }

    public static @NotNull Order sellOrder(@NotNull String productId, double price, int amount, long placedAt) {
        return sell(productId)
                .price(price)
                .amount(amount)
                .placedAt(placedAt)
                .build();
    }

    public static @NotNull Order withFill(
            @NotNull Order order,
            @NotNull UnitCount filled,
            @NotNull OrderStatus status
    ) {
        return from(order)
                .fill(filled)
                .predictedFill(0)
                .status(status)
                .build();
    }

    public static @NotNull Order withProgress(
            @NotNull Order order,
            @NotNull OrderProgress progress,
            @NotNull OrderStatus status
    ) {
        return from(order)
                .progress(progress)
                .status(status)
                .build();
    }

    public static @NotNull Order withClaimed(@NotNull Order order, @NotNull UnitCount claimed) {
        return from(order)
                .claimed(claimed)
                .build();
    }

    public static @NotNull Order withSlot(@NotNull Order order, @NotNull OrderSlotPosition slotPosition) {
        return from(order)
                .slot(slotPosition)
                .build();
    }

    public static @NotNull Order withPrice(@NotNull Order order, @NotNull PriceInfo price) {
        return from(order)
                .price(price)
                .build();
    }

    public static @NotNull Order withAttribution(@NotNull Order order, @NotNull OrderAttribution attribution) {
        return from(order)
                .attribution(attribution)
                .build();
    }

    public static @NotNull Order withLastUpdatedAt(@NotNull Order order, long lastUpdatedAt) {
        return from(order)
                .lastUpdatedAt(lastUpdatedAt)
                .build();
    }

    public static @NotNull Order withExpiresAt(@NotNull Order order, long expiresAt) {
        return order.withExpiresAt(expiresAt);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static int defaultSlotFor(TransactionType.Side side) {
        return side == TransactionType.Side.BUY ? DEFAULT_BUY_SLOT : DEFAULT_SELL_SLOT;
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Fluent builder for {@link Order} instances in tests. */
    public static final class Builder {
        private final @NotNull String productId;
        private final @NotNull TransactionType.Side side;

        private @NotNull UUID id = UUID.randomUUID();
        private @NotNull PriceInfo price = PriceInfo.exact(10.0);
        private int originalAmount = 100;
        private @NotNull UnitCount filled = UnitCount.ZERO;
        private @NotNull UnitCount claimed = UnitCount.ZERO;
        private int predictedFill;
        private @NotNull OrderSlotPosition slotPosition;
        private boolean slotExplicitlySet;
        private @NotNull OrderStatus status = OrderStatus.Set.INSTANCE;
        private LifecycleMode lifecycleMode = LifecycleMode.EXPLICIT;
        private long lifecycleTimestamp;
        private long placedAt;
        private @Nullable Long lastUpdatedAt;
        private @NotNull OrderAttribution attribution = OrderAttribution.Self.INSTANCE;
        private @NotNull OptionalLong expiresAt = OptionalLong.empty();

        private Builder(@NotNull String productId, @NotNull TransactionType.Side side) {
            this.productId = productId;
            this.side = side;
            this.slotPosition = new OrderSlotPosition.OnScreen(defaultSlotFor(side));
        }

        public @NotNull Builder id(@NotNull UUID id) {
            this.id = id;
            return this;
        }

        public @NotNull Builder price(double price) {
            this.price = PriceInfo.exact(price);
            return this;
        }

        public @NotNull Builder price(@NotNull PriceInfo price) {
            this.price = price;
            return this;
        }

        public @NotNull Builder unknownPrice() {
            this.price = PriceInfo.Unknown.INSTANCE;
            return this;
        }

        public @NotNull Builder amount(int originalAmount) {
            this.originalAmount = originalAmount;
            return this;
        }

        public @NotNull Builder fill(int filledAmount) {
            this.filled = UnitCount.exact(filledAmount);
            return this;
        }

        public @NotNull Builder fill(@NotNull UnitCount filled) {
            this.filled = filled;
            return this;
        }

        public @NotNull Builder predictedFill(int predictedFill) {
            this.predictedFill = predictedFill;
            return this;
        }

        public @NotNull Builder claimed(int claimedAmount) {
            this.claimed = UnitCount.exact(claimedAmount);
            return this;
        }

        public @NotNull Builder claimed(@NotNull UnitCount claimed) {
            this.claimed = claimed;
            return this;
        }

        public @NotNull Builder progress(@NotNull OrderProgress progress) {
            this.filled = progress.filled();
            this.claimed = progress.claimed();
            this.predictedFill = progress.predictedFill();

            return this;
        }

        public @NotNull Builder slot(int screenSlot) {
            return slot(new OrderSlotPosition.OnScreen(screenSlot));
        }

        public @NotNull Builder slot(@NotNull OrderSlotPosition slotPosition) {
            this.slotPosition = slotPosition;
            this.slotExplicitlySet = true;

            return this;
        }

        public @NotNull Builder unknownSlot() {
            return slot(OrderSlotPosition.Unknown.INSTANCE);
        }

        public @NotNull Builder status(@NotNull OrderStatus status) {
            this.status = status;
            this.lifecycleMode = LifecycleMode.EXPLICIT;

            return this;
        }

        public @NotNull Builder filledAt(long filledAt) {
            this.lifecycleMode = LifecycleMode.FILLED_AT;
            this.lifecycleTimestamp = filledAt;

            return this;
        }

        public @NotNull Builder partiallyFilled(int filledAmount, long filledAt) {
            this.filled = UnitCount.exact(filledAmount);
            this.lifecycleMode = LifecycleMode.PARTIALLY_FILLED;
            this.lifecycleTimestamp = filledAt;

            return this;
        }

        public @NotNull Builder expiredAt(long expiredAt) {
            this.lifecycleMode = LifecycleMode.EXPIRED_AT;
            this.lifecycleTimestamp = expiredAt;

            return this;
        }

        public @NotNull Builder placedAt(long placedAt) {
            this.placedAt = placedAt;
            return this;
        }

        public @NotNull Builder lastUpdatedAt(long lastUpdatedAt) {
            this.lastUpdatedAt = lastUpdatedAt;
            return this;
        }

        public @NotNull Builder attribution(@NotNull OrderAttribution attribution) {
            this.attribution = attribution;
            return this;
        }

        public @NotNull Builder selfInCoop() {
            return attribution(OrderAttribution.SelfInCoop.INSTANCE);
        }

        public @NotNull Builder coopPeer(@NotNull String username) {
            return attribution(OrderAttribution.CoopPeer.of(username));
        }

        public @NotNull Builder unknownCoopPeer() {
            return attribution(OrderAttribution.CoopPeer.UNKNOWN);
        }

        public @NotNull Builder expiresAt(long expiresAt) {
            this.expiresAt = OptionalLong.of(expiresAt);
            return this;
        }

        public @NotNull Builder expiresAt(@NotNull OptionalLong expiresAt) {
            this.expiresAt = expiresAt;
            return this;
        }

        public @NotNull Order build() {
            UnitCount resolvedFilled = filled;
            OrderStatus resolvedStatus = status;
            long resolvedLastUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : placedAt;

            switch (lifecycleMode) {
                case EXPLICIT -> {}
                case FILLED_AT -> {
                    resolvedFilled = UnitCount.exact(originalAmount);
                    resolvedStatus = new OrderStatus.Filled(lifecycleTimestamp);
                    resolvedLastUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : lifecycleTimestamp;
                }
                case PARTIALLY_FILLED -> {
                    resolvedStatus = OrderStatus.FillState.of(resolvedFilled.amount(), originalAmount, lifecycleTimestamp);
                    resolvedLastUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : lifecycleTimestamp;
                }
                case EXPIRED_AT -> {
                    OrderStatus.FillState interrupted = OrderStatus.FillState.of(
                            resolvedFilled.amount(), originalAmount, lifecycleTimestamp);
                    resolvedStatus = new OrderStatus.Expired(lifecycleTimestamp, interrupted);
                    resolvedLastUpdatedAt = lastUpdatedAt != null ? lastUpdatedAt : lifecycleTimestamp;
                }
            }

            OrderSlotPosition resolvedSlot = !slotExplicitlySet && resolvedStatus instanceof OrderStatus.Terminal
                    ? OrderSlotPosition.Terminal.INSTANCE
                    : slotPosition;

            return new Order(
                    id,
                    productId,
                    side,
                    price,
                    originalAmount,
                    new OrderProgress(resolvedFilled, claimed, predictedFill),
                    resolvedSlot,
                    resolvedStatus,
                    placedAt,
                    resolvedLastUpdatedAt,
                    attribution,
                    expiresAt);
        }

        private enum LifecycleMode {
            EXPLICIT,
            FILLED_AT,
            PARTIALLY_FILLED,
            EXPIRED_AT
        }
    }
}
