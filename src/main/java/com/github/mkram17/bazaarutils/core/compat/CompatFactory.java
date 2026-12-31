package com.github.mkram17.bazaarutils.core.compat;

import org.jspecify.annotations.NullMarked;

/** Lazy factory nested inside each processor-generated {@link CompatEntry}. */
@NullMarked
@FunctionalInterface
public interface CompatFactory<S> {
    S create();
}
