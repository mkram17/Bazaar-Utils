package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;

import com.google.common.collect.ImmutableList;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;

/** Paired ask and bid price levels (plus optional {@code quick_status} aggregates) for one product. */
@NullMarked
public record ProductSnapshot<O extends BazaarDataOrigin>(
        List<PriceLevel<O>> askLevels,
        List<PriceLevel<O>> bidLevels,
        ProductData.@Nullable Summary askSummary,
        ProductData.@Nullable Summary bidSummary
) {
    public ProductSnapshot {
        askLevels = ImmutableList.copyOf(askLevels);
        bidLevels = ImmutableList.copyOf(bidLevels);
    }
}
