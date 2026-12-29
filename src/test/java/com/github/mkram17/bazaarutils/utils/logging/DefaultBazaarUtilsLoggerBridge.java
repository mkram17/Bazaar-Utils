package com.github.mkram17.bazaarutils.utils.logging;

import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** Same-package test bridge exposing {@link DefaultBazaarUtilsLogger}'s package-private constructor. */
public final class DefaultBazaarUtilsLoggerBridge {
    private DefaultBazaarUtilsLoggerBridge() {}

    public static @NotNull DefaultBazaarUtilsLogger create(
            @NotNull Logger delegate,
            @NotNull String scope,
            boolean devEnvironment,
            @NotNull BooleanSupplier localPromotion,
            @NotNull LongSupplier nanoClock
    ) {
        return new DefaultBazaarUtilsLogger(delegate, scope, devEnvironment, localPromotion, nanoClock);
    }
}
