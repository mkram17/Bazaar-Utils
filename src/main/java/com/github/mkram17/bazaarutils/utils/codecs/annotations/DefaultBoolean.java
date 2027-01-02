package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Supplies a default {@code boolean} value when the field is absent during decoding. */
@NullMarked
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface DefaultBoolean {
    boolean value() default false;
}
