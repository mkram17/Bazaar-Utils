package com.github.mkram17.bazaarutils.core.module;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a compile-time-wired Bazaar Utils module managed by {@link BazaarUtilsModuleManager}.
 *
 * <p>Dependencies are injected via the class's unique public constructor: single bindings,
 * generic {@code ImmutableList<T>} / {@code ImmutableSet<T>} / {@code List<T>} / {@code Set<T>}
 * (including {@code ? extends T}), {@code ImmutableClassToInstanceMap<B>}, or {@code Optional<T>}.
 * Constructors must be pure field assignments; runtime side effects belong in
 * {@link com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit}.
 */
@NullMarked
@BazaarUtilsBinding
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
public @interface BazaarUtilsModule {
    InitPhase phase() default InitPhase.MAIN;

    /** Explicit side-effect ordering edges for dependencies not already expressed via constructor parameters. */
    Class<?>[] dependsOn() default {};

    /** Deterministic tie-breaker within the same {@link #phase()} (lower values run earlier). */
    int priority() default 0;
}
