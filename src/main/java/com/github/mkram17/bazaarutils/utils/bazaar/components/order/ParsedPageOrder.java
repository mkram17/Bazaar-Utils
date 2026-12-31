package com.github.mkram17.bazaarutils.utils.bazaar.components.order;

import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;

/**
 * Pairs a resolved {@link OrderInfo} with its screen-observed fill, claim, and expiry state.
 *
 * <dl>
 *   <dt>{@code observedStatus}</dt>
 *      <dd>Observed {@link OrderStatus}; {@link #expired()} is {@code true} when
 *       {@code Expired!} was present in lore.</dd>
 *   <dt>{@code expiry}</dt>
 *      <dd>Epoch ms and token precision computed from {@code Expires in Xh/m/s!} lore,
 *       stamped to {@code origin.observedAt()} with {@link ExpiryPrecision#EXPIRED} when
 *       {@code Expired!} was seen without a prior warning, or empty when neither token was present.</dd>
 * </dl>
 */
public record ParsedPageOrder(
        @NotNull OrderInfo info,
        @NotNull ItemInfo item,
        @NotNull UnitCount fill,
        @NotNull UnitCount claimable,
        @NotNull OrderAttribution attribution,
        @NotNull OrderStatus observedStatus,
        @NotNull Optional<ExpiryObservation> expiry,
        @NotNull FillBreakdown contributors
) {
    /**
     * The per-contributor fill breakdown parsed from a "Vendors:"/"Single vendor:"
     * (or "Customers:"/"Single customer:") lore block, if the item had one at all.
     */
    public record FillBreakdown(@NotNull List<Contribution> contributions, boolean truncated) {
        public static final FillBreakdown EMPTY = new FillBreakdown(List.of(), false);

        /** One contributor's exact unit count and a best-effort, cosmetic name/rank label. */
        public record Contribution(int amount, @NotNull String label) {}

        private int rawSum() {
            return contributions.stream().mapToInt(Contribution::amount).sum();
        }

        /**
         * The order's exact filled total, if this breakdown proves it — present only
         * when the visible list is complete ({@link #truncated} is {@code false}) and
         * at least one contribution was parsed.
         */
        public @NotNull OptionalInt exactFillTotal() {
            return !truncated && !contributions.isEmpty() ? OptionalInt.of(rawSum()) : OptionalInt.empty();
        }
    }

    /** Granularity of an observed order expiry token and its measurement window in milliseconds. */
    public enum ExpiryPrecision {
        HOURS(3_600_000L),
        MINUTES(60_000L),
        SECONDS(1_000L),
        EXPIRED(0L);

        private final long windowMs;

        ExpiryPrecision(long windowMs) {
            this.windowMs = windowMs;
        }

        public long windowMs() {
            return windowMs;
        }
    }

    /** Screen-observed expiry timestamp paired with the precision of the lore token it came from. */
    public record ExpiryObservation(long expiresAt, @NotNull ExpiryPrecision precision) {}

    public @NotNull OptionalLong expiresAt() {
        return expiry.isPresent() ? OptionalLong.of(expiry.get().expiresAt()) : OptionalLong.empty();
    }

    public int filledAmount() {
        return fill.amount();
    }

    public int claimableAmount() {
        return claimable.amount();
    }

    /** Filled − claimable, on the screen's own basis clamped to {@code originalAmount}. */
    public int screenClaimed(int originalAmount) {
        int clampedFill = Math.min(fill.amount(), originalAmount);
        int clampedClaimable = Math.clamp(claimable.amount(), 0, clampedFill);
        return Math.max(0, clampedFill - clampedClaimable);
    }

    /** Filled − claimable, on the screen's own basis using this entry's parsed volume. */
    public int screenClaimed() {
        return screenClaimed(info.getVolume());
    }

    /**
     * Suppresses abbreviation rounding residuals (e.g. exact vendor fill vs {@code k}-truncated
     * claimable) in debug logs while still reporting genuine partial-claim differences.
     */
    public int displayScreenClaimed() {
        if (!claimIsExact() && claimable.contains(fill.amount(), fill.upperSlack())) {
            return 0;
        }
        return screenClaimed();
    }

    /**
     * True when "Filled:" is exact — not k/M/B-abbreviated, fully filled, or
     * corroborated by an untruncated contributor breakdown.
     */
    public boolean fillIsExact() {
        return fill.isExact();
    }

    /** True when the raw claimable lore line used k/M/B abbreviation (items for BUY, coins for SELL). */
    public boolean claimableIsTruncated() {
        return claimable.isTruncated();
    }

    public boolean claimableIsZero() {
        return claimable.isZero();
    }

    /** Maximum under-report tolerance for this entry's observed fill count ({@code 0} when exact). */
    public int fillTolerance() {
        return fill.upperSlack();
    }

    /** Upper bound on true fill implied by this entry, used for nested-threshold matching order. */
    public int fillCeiling() {
        return fill.max();
    }

    /** {@code true} when both fill and claimable readings are exact, isolating partial claim deltas cleanly. */
    public boolean claimIsExact() {
        return fillIsExact() && !claimableIsTruncated();
    }

    public boolean expired() {
        return observedStatus instanceof OrderStatus.Expired;
    }
}
