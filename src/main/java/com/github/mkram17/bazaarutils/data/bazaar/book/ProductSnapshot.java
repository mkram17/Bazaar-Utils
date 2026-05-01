package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.google.common.collect.ImmutableList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** Paired ask and bid price levels (plus optional {@code quick_status} aggregates) for one product. */
public record ProductSnapshot<O extends BazaarDataOrigin>(
        @NotNull List<PriceLevel<O>> askLevels,
        @NotNull List<PriceLevel<O>> bidLevels,
        @Nullable ProductData.Summary askSummary,
        @Nullable ProductData.Summary bidSummary
) {
    public ProductSnapshot {
        askLevels = ImmutableList.copyOf(askLevels);
        bidLevels = ImmutableList.copyOf(bidLevels);
    }

    public ProductSnapshot(@NotNull List<PriceLevel<O>> askLevels, @NotNull List<PriceLevel<O>> bidLevels) {
        this(askLevels, bidLevels, null, null);
    }

    public @NotNull List<PriceLevel<O>> levelsFor(@NotNull PriceType type) {
        return type == PriceType.INSTABUY ? askLevels : bidLevels;
    }

    public @Nullable ProductData.Summary summaryFor(@NotNull PriceType type) {
        return type == PriceType.INSTABUY ? askSummary : bidSummary;
    }
}