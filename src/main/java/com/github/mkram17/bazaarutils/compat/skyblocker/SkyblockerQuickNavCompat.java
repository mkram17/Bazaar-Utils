package com.github.mkram17.bazaarutils.compat.skyblocker;

import com.github.mkram17.bazaarutils.core.compat.CompatProvider;
import com.github.mkram17.bazaarutils.core.compat.interfaces.ContainerTopClearanceCompat;

import de.hysky.skyblocker.config.SkyblockerConfigManager;
import org.jspecify.annotations.NullMarked;

/** Clears Skyblocker's QuickNav tabs positioned above Bazaar container screens. */
@NullMarked
@CompatProvider(
        modId = "skyblocker",
        versionRange = ">=6.0.0",
        service = ContainerTopClearanceCompat.class
)
public final class SkyblockerQuickNavCompat implements ContainerTopClearanceCompat {
    private static final int QUICK_NAV_CLEARANCE_PX = 26;

    public SkyblockerQuickNavCompat() {
        // Probe Skyblocker config ABI eagerly so CompatRegistry marks mismatches Failed at init time.
        var config = SkyblockerConfigManager.get();
        if (config != null && config.quickNav != null) {
            boolean ignored = config.quickNav.enableQuickNav;
        }
    }

    @Override
    public int topClearancePixels() {
        var config = SkyblockerConfigManager.get();

        return config != null && config.quickNav != null && config.quickNav.enableQuickNav
                ? QUICK_NAV_CLEARANCE_PX
                : DEFAULT_CLEARANCE_PX;
    }
}
