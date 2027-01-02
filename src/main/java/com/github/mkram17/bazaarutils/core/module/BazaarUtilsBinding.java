package com.github.mkram17.bazaarutils.core.module;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Core meta-annotation marking a type, {@code public static final} field, factory method,
 * or stereotype annotation as a compile-time-wired binding managed by
 * {@code BazaarUtilsModuleProcessor}.
 *
 * <p>Uses {@link RetentionPolicy#CLASS} so downstream source sets (such as {@code src/compat/*})
 * can inspect stereotype meta-annotations during compilation without runtime reflection overhead.
 */
@NullMarked
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.CLASS)
public @interface BazaarUtilsBinding {
    InitPhase phase() default InitPhase.MAIN;

    /** Explicit side-effect ordering edges for dependencies not already expressed via parameters. */
    Class<?>[] dependsOn() default {};

    /** Deterministic tie-breaker within the same {@link #phase()} (lower values run earlier). */
    int priority() default 0;

    /** Compile-time supertype enforced on every target annotated directly or via a stereotype. */
    Class<?> contract() default Object.class;
}
