package com.github.mkram17.bazaarutils.core.compat;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a compatibility provider under {@code compat/<mod>/}.
 *
 * <p>Processed at compile time by {@code CompatProviderProcessor}, which validates
 * {@link #versionRange()} via Fabric's {@code VersionPredicate.parse} and emits a
 * {@link CompatEntry} plus {@code META-INF/services} registration.
 */
@NullMarked
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface CompatProvider {
    String modId();

    String versionRange() default "*";

    /** Priority relative to other providers for the same service; lower values take precedence. */
    int priority() default 0;

    Class<?> service();
}
