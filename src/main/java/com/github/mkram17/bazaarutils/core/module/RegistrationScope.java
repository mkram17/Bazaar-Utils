package com.github.mkram17.bazaarutils.core.module;

import org.jetbrains.annotations.NotNull;

import java.util.Optional;

/**
 * Holds the listener instance being registered for the dynamic extent of {@link #wrap}.
 *
 * <p>{@code EventPredicateProvider.getPredicate(Method)} only receives the method, never the
 * instance. Binding this {@link ScopedValue} immediately before registration — where predicates
 * are built synchronously — lets providers like {@code ToggleableFeaturePredicateProvider}
 * close over the actual concrete subclass instance (e.g. {@code RestrictionHelper} subclasses).
 */
public final class RegistrationScope {
    private static final ScopedValue<RegistrationScope> CURRENT = ScopedValue.newInstance();

    private final Object instance;

    private RegistrationScope(@NotNull Object instance) {
        this.instance = instance;
    }

    /**
     * Binds {@code instance} as the active scope for the duration of {@code action}.
     * Nested calls automatically restore the enclosing scope on exit.
     */
    public static void wrap(@NotNull Object instance, @NotNull Runnable action) {
        ScopedValue.where(CURRENT, new RegistrationScope(instance)).run(action);
    }

    public static @NotNull Optional<RegistrationScope> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    public @NotNull Object getInstance() {
        return instance;
    }
}
