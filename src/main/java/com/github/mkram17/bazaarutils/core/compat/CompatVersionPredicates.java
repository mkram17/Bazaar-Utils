package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jspecify.annotations.NullMarked;

/** Helper invoked by processor-generated {@link CompatEntry} static initializers. */
@NullMarked
public final class CompatVersionPredicates {
    private CompatVersionPredicates() {}

    public static VersionPredicate parse(String range) {
        try {
            return VersionPredicate.parse(range);
        } catch (VersionParsingException exception) {
            throw new IllegalArgumentException("Invalid Fabric version predicate: '" + range + "'", exception);
        }
    }
}
