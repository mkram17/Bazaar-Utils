package com.github.mkram17.bazaarutils.core;

import org.jspecify.annotations.NullMarked;

@NullMarked
public interface ToggleableFeature {
    boolean isEnabled();
}
