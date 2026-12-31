package com.github.mkram17.bazaarutils.events.bazaar.data;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

/**
 * Fired after any mutation to a single product's order book — a snapshot splice, optimistic
 * placement, fill decrement, or cancel decrement.
 *
 * <p>Subscribers that maintain derived state (order competitive position, price suggestions)
 * should recompute in response to this event rather than caching pre-computed conclusions across book updates.
 */
@NullMarked
public class BazaarDataUpdateEvent extends SkyBlockEvent {
    @Getter
    private final String productId;

    @Getter
    private final BazaarDataOrigin origin;

    public BazaarDataUpdateEvent(String productId, BazaarDataOrigin origin) {
        this.productId = productId;
        this.origin = origin;
    }
}