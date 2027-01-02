package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Reads a missing-field fallback during decoding from the enclosing {@link GenerateCodec}
 * record's {@link CodecDefault} template instance via this component's accessor.
 */
@NullMarked
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface UseDefault {}
