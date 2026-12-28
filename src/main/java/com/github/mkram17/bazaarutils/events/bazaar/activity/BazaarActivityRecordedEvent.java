package com.github.mkram17.bazaarutils.events.bazaar.activity;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.ProfileScoped;

import lombok.Getter;
import org.jspecify.annotations.NullMarked;
import tech.thatgravyboat.skyblockapi.api.events.base.SkyBlockEvent;

/**
 * Fired after {@code BazaarActivityRecorder} commits a new or updated
 * {@link BazaarActivityRecord} into {@code BazaarActivityStorage} for a profile.
 */
@NullMarked
public final class BazaarActivityRecordedEvent extends SkyBlockEvent implements ProfileScoped {
    @Getter
    private final ProfileKey profileKey;

    @Getter
    private final BazaarActivityRecord record;

    public BazaarActivityRecordedEvent(ProfileKey profileKey, BazaarActivityRecord record) {
        this.profileKey = profileKey;
        this.record = record;
    }
}
