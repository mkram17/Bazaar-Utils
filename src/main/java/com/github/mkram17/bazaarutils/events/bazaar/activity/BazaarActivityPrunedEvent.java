package com.github.mkram17.bazaarutils.events.bazaar.activity;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.ProfileScoped;

import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

import java.util.List;

/**
 * Fired after {@code BazaarActivityStorage} removes activity records for a profile
 * due to retention pruning or an explicit clear.
 */
@NullMarked
public final class BazaarActivityPrunedEvent extends SkyBlockEvent implements ProfileScoped {
    @Getter
    private final ProfileKey profileKey;

    @Getter
    private final List<BazaarActivityRecord> prunedRecords;

    public BazaarActivityPrunedEvent(
            ProfileKey profileKey,
            List<BazaarActivityRecord> prunedRecords
    ) {
        this.profileKey = profileKey;
        this.prunedRecords = List.copyOf(prunedRecords);
    }
}
