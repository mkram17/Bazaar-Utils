package com.github.mkram17.bazaarutils.utils.bazaar.market.price;

import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import org.jetbrains.annotations.NotNull;

/**
 * Competitive standing of an order relative to the current top of book on its side.
 *
 * <ul>
 *   <li>{@link #COMPETITIVE} — no orders ahead; this price is the best available.</li>
 *   <li>{@link #MATCHED} — tied with the best price, but at least one external order
 *       also occupies the level (excludes the player's own when self-outbid is off).</li>
 *   <li>{@link #OUTBID} — at least one order is strictly ahead in the queue.</li>
 * </ul>
 */
public enum PricingPosition {
    COMPETITIVE,
    MATCHED,
    OUTBID;

    /**
     * Returns the price that places an order at this standing relative to {@code market},
     * clamped to Hypixel's placement bounds.
     *
     * <p>COMPETITIVE steps 0.1 coins in the better direction (above market for bids, below for asks).
     * MATCHED returns {@code market} unchanged. OUTBID steps 0.1 coins in the worse direction.
     * The result is then clamped between {@link PriceInfo#MINIMUM_PRICE} and Hypixel's
     * bid floor / ask ceiling.
     *
     * @param market      the current top-of-book market price
     * @param transaction the transaction type and method context
     * @return the adjusted price
     */
    public double adjust(double market, TransactionType transaction) {
        boolean higherIsBetter = transaction.higherIsBetter();

        double raw = PriceInfo.truncateNum(switch (this) {
            case COMPETITIVE -> higherIsBetter ? market + 0.1 : market - 0.1;
            case MATCHED -> market;
            case OUTBID -> higherIsBetter ? market - 0.1 : market + 0.1;
        });

        if (higherIsBetter) {
            // Raise to the stricter of the absolute floor and Hypixel's 2/3 bid floor.
            return Math.max(Math.max(PriceInfo.MINIMUM_PRICE, PriceInfo.minimumBid(market)), raw);
        } else {
            // Clamp between the absolute floor and Hypixel's 3/2 ask ceiling.
            double maxAsk = Math.max(PriceInfo.MINIMUM_PRICE, PriceInfo.maximumAsk(market));
            return Math.clamp(raw, PriceInfo.MINIMUM_PRICE, maxAsk);
        }
    }

    /**
     * Evaluates competitive standing from ahead-level count, market {@link PriceLevel.Occupancy},
     * and the player's own tolerated occupancy under {@code basis}.
     */
    public static @NotNull PricingPosition of(
            int ahead,
            @NotNull PriceLevel.Occupancy market,
            @NotNull PriceLevel.Occupancy toleratedSelf,
            @NotNull PriceLevel.Basis basis) {
        if (ahead > 0) return OUTBID;

        return basis.hasExternal(market, toleratedSelf) ? MATCHED : COMPETITIVE;
    }

    /**
     * The raw market facts behind an order's standing, before any policy ({@code selfOutbid}
     * or {@link PriceLevel.Basis}) is applied.
     *
     * @param ahead   number of price levels strictly ahead in the queue (a better price). If > 0,
     *                the order is outbid outright — policy plays no part in that case.
     * @param market  aggregate {@link PriceLevel.Occupancy} resting at this exact price level.
     * @param own     aggregate {@link PriceLevel.Occupancy} of the player's active orders here.
     * @param subject {@link PriceLevel.Occupancy} of the specific order being evaluated under
     *                self-outbid, or {@link PriceLevel.Occupancy#EMPTY} for a hypothetical placement.
     */
    public record PositionContext(
            int ahead,
            @NotNull PriceLevel.Occupancy market,
            @NotNull PriceLevel.Occupancy own,
            @NotNull PriceLevel.Occupancy subject
    ) implements Describable {
        public static @NotNull PositionContext outbid(int ahead) {
            return new PositionContext(ahead, PriceLevel.Occupancy.EMPTY, PriceLevel.Occupancy.EMPTY, PriceLevel.Occupancy.EMPTY);
        }

        /**
         * Classifies this standing into a {@link PricingPosition} under explicit {@code basis}.
         *
         * @param selfOutbid when {@code true}, only {@link #subject()} is excluded from external
         *                   competition; when {@code false}, all {@link #own()} orders are excluded
         * @param basis      which occupancy coordinates to compare against market supply
         *
         * @return the resulting competitive position
         */
        public @NotNull PricingPosition classify(boolean selfOutbid, @NotNull PriceLevel.Basis basis) {
            return of(ahead, market, selfOutbid ? subject : own, basis);
        }

        /** @see #classify(boolean, PriceLevel.Basis) */
        public @NotNull PricingPosition classify(boolean selfOutbid) {
            return classify(selfOutbid, PriceLevel.ownershipBasis());
        }

        @Override
        public @NotNull String describe() {
            if (ahead > 0
                    && market.equals(PriceLevel.Occupancy.EMPTY)
                    && own.equals(PriceLevel.Occupancy.EMPTY)
                    && subject.equals(PriceLevel.Occupancy.EMPTY)) {
                return "ahead=%d".formatted(ahead);
            }

            String base = "ahead=%d market=[%s] own=[%s]".formatted(ahead, market.describe(), own.describe());

            return subject.equals(PriceLevel.Occupancy.EMPTY) ? base : base + " subject=[" + subject.describe() + "]";
        }
    }
}