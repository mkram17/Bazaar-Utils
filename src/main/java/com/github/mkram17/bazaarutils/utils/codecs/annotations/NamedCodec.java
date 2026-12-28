package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Selects a specific {@link IncludedCodec#named()} codec for a {@link GenerateCodec} component. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface NamedCodec {
    String value();
}
