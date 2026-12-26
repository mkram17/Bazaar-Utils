package com.github.mkram17.bazaarutils.testsupport.utils.bazaar.components.order;

import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.ItemInfoFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;

/** Fluent {@link ParsedPageOrder} builder for Orders-screen parser and data-source tests. */
public final class ParsedPageOrderFixtures {
    private static final int DEFAULT_BUY_SLOT = 19;
    private static final int DEFAULT_SELL_SLOT = 10;

    private ParsedPageOrderFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull Builder buy(@NotNull String productId) {
        return new Builder(productId, TransactionType.Side.BUY);
    }

    public static @NotNull Builder sell(@NotNull String productId) {
        return new Builder(productId, TransactionType.Side.SELL);
    }

    public static @NotNull Builder entry(@NotNull String productId, @NotNull TransactionType.Side side) {
        return new Builder(productId, side);
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Fluent builder for {@link ParsedPageOrder} instances in tests. */
    public static final class Builder {
        private final @NotNull String productId;
        private final @NotNull TransactionType.Side side;

        private int slot;
        private @NotNull String name;
        private double price = 10.0;
        private int volume = 100;
        private @NotNull UnitCount filled = UnitCount.ZERO;
        private @NotNull UnitCount claimable = UnitCount.ZERO;
        private @NotNull OrderAttribution attribution = OrderAttribution.Self.INSTANCE;
        private @Nullable OrderStatus status;
        private @NotNull Optional<ParsedPageOrder.ExpiryObservation> expiry = Optional.empty();
        private @NotNull ParsedPageOrder.FillBreakdown contributors = ParsedPageOrder.FillBreakdown.EMPTY;

        private Builder(@NotNull String productId, @NotNull TransactionType.Side side) {
            this.productId = productId;
            this.side = side;
            this.slot = side == TransactionType.Side.BUY ? DEFAULT_BUY_SLOT : DEFAULT_SELL_SLOT;
            this.name = productId;
        }

        public @NotNull Builder slot(int slot) {
            this.slot = slot;
            return this;
        }

        public @NotNull Builder name(@NotNull String name) {
            this.name = name;
            return this;
        }

        public @NotNull Builder price(double price) {
            this.price = price;
            return this;
        }

        public @NotNull Builder volume(int volume) {
            this.volume = volume;
            return this;
        }

        public @NotNull Builder filled(int filled) {
            this.filled = UnitCount.exact(filled);
            return this;
        }

        public @NotNull Builder filled(@NotNull UnitCount filled) {
            this.filled = filled;
            return this;
        }

        public @NotNull Builder claimable(int claimable) {
            this.claimable = UnitCount.exact(claimable);
            return this;
        }

        public @NotNull Builder claimable(@NotNull UnitCount claimable) {
            this.claimable = claimable;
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

        public @NotNull Builder status(@NotNull OrderStatus status) {
            this.status = status;
            return this;
        }

        public @NotNull Builder expiry(@NotNull Optional<ParsedPageOrder.ExpiryObservation> expiry) {
            this.expiry = expiry;
            return this;
        }

        public @NotNull Builder expiry(@NotNull ParsedPageOrder.ExpiryObservation expiry) {
            this.expiry = Optional.of(expiry);
            return this;
        }

        public @NotNull Builder expiryHours(long expiresAt) {
            return expiry(new ParsedPageOrder.ExpiryObservation(expiresAt, ParsedPageOrder.ExpiryPrecision.HOURS));
        }

        public @NotNull Builder expiryMinutes(long expiresAt) {
            return expiry(new ParsedPageOrder.ExpiryObservation(expiresAt, ParsedPageOrder.ExpiryPrecision.MINUTES));
        }

        public @NotNull Builder expirySeconds(long expiresAt) {
            return expiry(new ParsedPageOrder.ExpiryObservation(expiresAt, ParsedPageOrder.ExpiryPrecision.SECONDS));
        }

        public @NotNull Builder expiredAt(long expiresAt) {
            return expiry(new ParsedPageOrder.ExpiryObservation(expiresAt, ParsedPageOrder.ExpiryPrecision.EXPIRED));
        }

        public @NotNull Builder contributors(@NotNull ParsedPageOrder.FillBreakdown contributors) {
            this.contributors = contributors;
            return this;
        }

        public @NotNull ParsedPageOrder build() {
            var info = OrderInfo.of(name, productId, side, price, volume, true);
            var item = ItemInfoFixtures.itemInfo(slot, (side == TransactionType.Side.BUY ? "BUY " : "SELL ") + name);
            OrderStatus resolvedStatus = status != null
                    ? status
                    : OrderStatus.FillState.of(filled.amount(), volume, 0L);
            return new ParsedPageOrder(info, item, filled, claimable, attribution, resolvedStatus, expiry, contributors);
        }
    }
}
