package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.data.stored.ProfileScoped;
import com.github.mkram17.bazaarutils.utils.Describable;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Domain event normalized for notification batching, routing, and rendering.
 */
public interface NotificationSubject extends Describable, ProfileScoped {
    @NotNull NotificationTopic topic();

    /**
     * Grouping key used by the notification batch buffer.
     * Subjects with equal {@code batchKey()} coalesce within the same active batch window.
     */
    @NotNull Object batchKey();

    /** Optional representative item icon for visual buses such as {@link NotificationBusType#TOAST}. */
    default @Nullable ItemStack icon() {
        return null;
    }
}
