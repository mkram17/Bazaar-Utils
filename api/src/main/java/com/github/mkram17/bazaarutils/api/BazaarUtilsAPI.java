package com.github.mkram17.bazaarutils.api;

import java.util.Set;

/**
 * Public API facade for Bazaar Utils extensions.
 *
 * <p>Extensions interact through {@link BazaarUtilsExtension} registered under the
 * {@value BazaarUtilsExtension#ENTRYPOINT_KEY} Fabric entrypoint.
 */
public interface BazaarUtilsAPI {
    int API_VERSION = 1;

    int apiVersion();

    boolean isInitialized();

    Set<String> loadedExtensionModIds();

    /** Service provider interface implemented by Bazaar Utils itself. */
    interface Provider {
        BazaarUtilsAPI get();
    }

    /** Returns the singleton API instance provided by Bazaar Utils. */
    static BazaarUtilsAPI getInstance() {
        return BazaarUtilsApiHolder.INSTANCE;
    }
}
