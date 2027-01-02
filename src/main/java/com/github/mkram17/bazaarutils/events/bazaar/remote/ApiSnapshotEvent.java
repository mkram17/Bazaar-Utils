package com.github.mkram17.bazaarutils.events.bazaar.remote;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductSnapshot;

import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.Map;

/**
 * Carries a full Bazaar book snapshot from one Hypixel API poll.
 *
 * <p>Posted on the game thread by
 * {@link com.github.mkram17.bazaarutils.data.bazaar.sources.remote.ApiSnapshotDataSource} once
 * the snapshot has been settled. All subscribers run on the game thread and require no further
 * marshalling.
 *
 * <p>{@code snapshot} maps each product ID to its paired bid and ask levels as of
 * {@code timestamp} ({@code lastUpdated} from the API reply). Identical consecutive snapshots
 * are suppressed at the fetcher — if this event fires, at least one product changed.
 */
@NullMarked
public class ApiSnapshotEvent extends SkyBlockEvent {
    @Getter
    private final Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> snapshot;

    @Getter
    private final BazaarDataOrigin.ApiSnapshot origin;

    public ApiSnapshotEvent(
            Map<String, ProductSnapshot<BazaarDataOrigin.ApiSnapshot>> snapshot,
            BazaarDataOrigin.ApiSnapshot origin) {
        this.snapshot = snapshot;
        this.origin = origin;
    }

    public long getTimestamp() {
        return origin.timestamp();
    }
}
