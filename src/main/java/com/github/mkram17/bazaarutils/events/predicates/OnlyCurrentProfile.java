package com.github.mkram17.bazaarutils.events.predicates;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Restricts a {@code @Subscription} handler to firings of a
 * {@link com.github.mkram17.bazaarutils.data.stored.ProfileScoped} event whose profile is the one
 * currently active.
 */
@NullMarked
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OnlyCurrentProfile {}
