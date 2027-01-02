package com.github.mkram17.bazaarutils.data.stored;

import org.jspecify.annotations.NullMarked;

/**
 * Capability interface for any event, notification subject, or domain record scoped to a
 * specific {@link ProfileKey} — not necessarily whichever SkyBlock profile is currently active.
 *
 * <p>Used by {@link com.github.mkram17.bazaarutils.events.predicates.OnlyCurrentProfile}
 * and {@link com.github.mkram17.bazaarutils.utils.notifications.NotificationCondition#currentProfileOnly()}
 * to gate handlers and buses uniformly without duplicating profile checks.
 */
@NullMarked
public interface ProfileScoped {
    ProfileKey getProfileKey();

    /** {@code true} when this object's profile matches the currently active SkyBlock profile. */
    default boolean isCurrentProfile() {
        return getProfileKey().isCurrent();
    }
}
