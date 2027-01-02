package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a non-private {@code static final} default template instance on a {@link GenerateCodec}
 * record. Components annotated with {@link UseDefault} read their missing-field fallback from
 * this instance via their record accessor.
 */
@NullMarked
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.SOURCE)
public @interface CodecDefault {}
