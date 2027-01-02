package com.github.mkram17.bazaarutils.utils.storage.profile;

import org.jspecify.annotations.NullMarked;

import java.util.UUID;

/** One (player, profile) pair — the key every storage primitive in this package addresses by. */
@NullMarked
public record ProfileIdentity(UUID playerUuid, String profileName) {
    public ProfileIdentity {
        if (profileName.isBlank()) {
            throw new IllegalArgumentException("ProfileIdentity profileName must not be blank");
        }
    }

    /** For log lines only — not a serialization format. */
    @Override
    public String toString() {
        return playerUuid + ":" + profileName;
    }
}
