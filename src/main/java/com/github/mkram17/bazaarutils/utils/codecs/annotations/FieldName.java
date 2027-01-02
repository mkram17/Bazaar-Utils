package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Overrides the serialized JSON key name for a {@link GenerateCodec} record component or {@link CodecCreator} parameter. */
@NullMarked
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface FieldName {
    String value();
}
