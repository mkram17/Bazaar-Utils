package com.github.mkram17.bazaarutils.events.bazaar;

import com.github.mkram17.bazaarutils.data.bazaar.book.remote.CustomBazaarReply;
import lombok.Getter;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;
import org.jetbrains.annotations.NotNull;

/**
 * Event fired when bazaar data is updated from the Hypixel API.
 * <p>
 * This event is triggered whenever fresh bazaar market data is retrieved from the Hypixel API.
 * It provides access to the converted custom bazaar reply containing all current market prices,
 * volumes, and other bazaar statistics.
 * </p>
 */
public final class BazaarDataUpdateEvent extends SkyBlockEvent {
    /**
     * The converted bazaar data reply containing current market information.
     */
    @Getter
    private final CustomBazaarReply bazaarReply;

    public BazaarDataUpdateEvent(@NotNull CustomBazaarReply bazaarReply) {
        this.bazaarReply = bazaarReply;
    }
}