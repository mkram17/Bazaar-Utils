package com.github.mkram17.bazaarutils.core.compat;

import org.jetbrains.annotations.NotNull;

/** Lazy factory nested inside each processor-generated {@link CompatEntry}. */
@FunctionalInterface
public interface CompatFactory<S> {
    @NotNull S create();
}
