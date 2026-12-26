package com.github.mkram17.bazaarutils.events.bazaar.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;
import lombok.Getter;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Map;

/**
 * Carries a full Bazaar book snapshot from one Hypixel API poll.
 *
 * <p>Posted on the game thread by
 * {@link com.github.mkram17.bazaarutils.data.bazaar.book.remote.BazaarApiFetcher} immediately
 * after conversion. All subscribers run on the game thread and require no further marshalling.
 *
 * <p>{@code snapshot} maps each product ID to its paired bid and ask levels as of
 * {@code timestamp} ({@code lastUpdated} from the API reply). Identical consecutive snapshots
 * are suppressed at the fetcher — if this event fires, at least one product changed.
 */
public class ApiSnapshotEvent extends SkyBlockEvent {
    @Getter
    private final Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> snapshot;

    @Getter
    private final BazaarDataOrigin.ApiSnapshot origin;

    public ApiSnapshotEvent(
            @NotNull Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> snapshot,
            @NotNull BazaarDataOrigin.ApiSnapshot origin) {
        this.snapshot = snapshot;
        this.origin = origin;
    }

    public long getTimestamp() {
        return origin.timestamp();
    }
}