package com.github.mkram17.bazaarutils.core.compat.interfaces;

/** Vertical pixel clearance needed above a container screen to avoid overlapping another mod's header UI. */
@FunctionalInterface
public interface ContainerTopClearanceCompat {
    int DEFAULT_CLEARANCE_PX = 5;

    int topClearancePixels();
}
