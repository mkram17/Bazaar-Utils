package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jspecify.annotations.NullMarked;

/**
 * Metadata and lazy factory descriptor for a single optional-mod compatibility provider.
 *
 * <p>Generated per {@link CompatProvider} in {@code compat/<mod>/}
 * and discovered via {@link java.util.ServiceLoader}.
 */
@NullMarked
public interface CompatEntry<S> {
    String modId();

    VersionPredicate versionRange();

    int priority();

    String implementationName();

    Class<S> type();

    CompatFactory<S> factory();
}
