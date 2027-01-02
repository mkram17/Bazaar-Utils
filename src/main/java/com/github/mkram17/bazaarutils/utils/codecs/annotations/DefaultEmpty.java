package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Defaults an absent {@code List}, {@code Set}, {@code Map}, {@code ImmutableList}, {@code ImmutableSet}, or {@code ImmutableMap} component to its empty immutable collection. */
@NullMarked
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface DefaultEmpty {}
