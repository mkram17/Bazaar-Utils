package com.github.mkram17.bazaarutils.api.v1;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

import java.util.Set;

/**
 * Public API facade for Bazaar Utils extensions.
 *
 * <p>Extensions interact through {@link BazaarUtilsExtension} registered under the
 * {@value BazaarUtilsExtension#ENTRYPOINT_KEY} Fabric entrypoint.
 */
@NullMarked
@ApiStatus.NonExtendable
public interface BazaarUtilsAPI {
    int API_VERSION = 1;

    int apiVersion();

    boolean isInitialized();

    Set<String> loadedExtensionModIds();

    /** Returns the singleton API instance provided by Bazaar Utils. */
    static BazaarUtilsAPI getInstance() {
        return BazaarUtilsApiHolder.INSTANCE;
    }
}
