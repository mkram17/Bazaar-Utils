package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a non-private {@code static} factory method on a {@link GenerateCodec} record to invoke
 * during decoding instead of the canonical constructor. Keeps domain constructors strict when
 * legacy optional fields require fallback computation.
 */
@NullMarked
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface CodecCreator {}
