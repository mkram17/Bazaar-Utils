package com.github.mkram17.bazaarutils.api.v1;

import org.jspecify.annotations.NullMarked;

import java.util.ServiceLoader;

/** Package-private lazy holder keeping {@link ServiceLoader} lookup out of {@link BazaarUtilsAPI}'s public API. */
@NullMarked
final class BazaarUtilsApiHolder {
    static final BazaarUtilsAPI INSTANCE = ServiceLoader.load(
                    BazaarUtilsAPI.class,
                    BazaarUtilsAPI.class.getClassLoader())
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("No BazaarUtilsAPI implementation found on classpath"));

    private BazaarUtilsApiHolder() {}
}
