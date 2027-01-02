package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Registers a {@code public static final Codec<T>} or {@code MapCodec<T>} field with
 * {@code BazaarUtilsCodecProcessor}.
 */
@NullMarked
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.SOURCE)
public @interface IncludedCodec {
    /** Optional explicit codec lookup name referenced via {@link NamedCodec}. */
    String named() default "";

    /** When {@code true}, allows this {@code Codec<T>} to serialize {@code Map<T, ?>} keys. */
    boolean keyable() default false;
}
