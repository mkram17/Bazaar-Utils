package com.github.mkram17.bazaarutils.events.bazaar.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;

import com.google.common.collect.ImmutableSet;
import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.Set;

/**
 * Fired after any mutation to one or more products' order books or market summaries — an API
 * snapshot sweep, GUI splice, optimistic placement, fill decrement, expiry, or cancel decrement.
 *
 * <p>Carries two disjoint-concern product sets:
 * <ul>
 *     <li>{@link #getBookChangedProducts()} — products whose L2 price-level book changed.</li>
 *     <li>{@link #getSummaryChangedProducts()} — products whose API summary fields changed.</li>
 * </ul>
 * Consumers that only care about L2 order-book structure (such as position monitoring) should
 * inspect {@link #getBookChangedProducts()} or {@link #affectsBook(String)} so summary-only
 * ticks do not cause unnecessary recomputation.
 */
@NullMarked
public final class BazaarDataUpdateEvent extends SkyBlockEvent {
    @Getter
    private final ImmutableSet<String> bookChangedProducts;

    @Getter
    private final ImmutableSet<String> summaryChangedProducts;

    @Getter
    private final BazaarDataOrigin origin;

    public BazaarDataUpdateEvent(
            Set<String> bookChangedProducts,
            Set<String> summaryChangedProducts,
            BazaarDataOrigin origin
    ) {
        this.bookChangedProducts = ImmutableSet.copyOf(bookChangedProducts);
        this.summaryChangedProducts = ImmutableSet.copyOf(summaryChangedProducts);
        this.origin = origin;
    }

    public static BazaarDataUpdateEvent ofBook(String productId, BazaarDataOrigin origin) {
        return new BazaarDataUpdateEvent(ImmutableSet.of(productId), ImmutableSet.of(), origin);
    }

    public static BazaarDataUpdateEvent ofBook(Set<String> bookChangedProducts, BazaarDataOrigin origin) {
        return new BazaarDataUpdateEvent(bookChangedProducts, ImmutableSet.of(), origin);
    }

    public static BazaarDataUpdateEvent of(
            Set<String> bookChangedProducts,
            Set<String> summaryChangedProducts,
            BazaarDataOrigin origin
    ) {
        return new BazaarDataUpdateEvent(bookChangedProducts, summaryChangedProducts, origin);
    }

    public boolean affectsBook(String productId) {
        return bookChangedProducts.contains(productId);
    }

    public boolean affectsSummary(String productId) {
        return summaryChangedProducts.contains(productId);
    }

    public boolean affects(String productId) {
        return affectsBook(productId) || affectsSummary(productId);
    }
}
