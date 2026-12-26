package com.github.mkram17.bazaarutils.core.compat;

import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.jetbrains.annotations.NotNull;

/**
 * Metadata and lazy factory descriptor for a single optional-mod compatibility provider.
 *
 * <p>Generated per {@link CompatProvider} into each isolated {@code src/compat/*} source set
 * and discovered via {@link java.util.ServiceLoader}.
 */
public interface CompatEntry<S> {
    @NotNull String modId();

    @NotNull VersionPredicate versionRange();

    int priority();

    @NotNull String implementationName();

    @NotNull Class<S> type();

    @NotNull CompatFactory<S> factory();
}
