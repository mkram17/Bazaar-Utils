package com.github.mkram17.bazaarutils.core.module;

import org.jspecify.annotations.NullMarked;

/** Initialization phases executed strictly in enum ordinal order. */
@NullMarked
public enum InitPhase {
    PRE_INIT,
    MAIN,
    LATE_INIT
}
