package com.github.mkram17.bazaarutils.api;

import java.util.ServiceLoader;

/** Package-private lazy holder keeping {@link ServiceLoader} lookup out of {@link BazaarUtilsAPI}'s public API. */
final class BazaarUtilsApiHolder {
    static final BazaarUtilsAPI INSTANCE = ServiceLoader.load(
                    BazaarUtilsAPI.Provider.class,
                    BazaarUtilsAPI.class.getClassLoader())
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No BazaarUtilsAPI.Provider found on classpath"))
            .get();

    private BazaarUtilsApiHolder() {}
}
