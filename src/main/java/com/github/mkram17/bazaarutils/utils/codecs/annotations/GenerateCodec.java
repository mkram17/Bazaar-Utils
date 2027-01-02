package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a companion {@code <Type>Codec} class in the same package as the annotated record
 * (standard object {@code MapCodec<T>} + {@code Codec<T>}, or {@code inline = true}
 * single-component {@code xmap} {@code Codec<T>}) or enum ({@code CodecUtils.enumCodec(...)}).
 */
@NullMarked
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface GenerateCodec {
    /** When {@code true}, encodes a 1-component record directly as its wrapped value via {@code xmap}. */
    boolean inline() default false;
}
