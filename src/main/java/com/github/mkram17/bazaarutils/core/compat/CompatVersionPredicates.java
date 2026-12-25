package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;

/** Helper invoked by processor-generated {@link CompatEntry} static initializers. */
public final class CompatVersionPredicates {
    private CompatVersionPredicates() {}

    public static @NotNull VersionPredicate parse(@NotNull String range) {
        try {
            return VersionPredicate.parse(range);
        } catch (VersionParsingException exception) {
            throw new IllegalArgumentException("Invalid Fabric version predicate: '" + range + "'", exception);
        }
    }
}
