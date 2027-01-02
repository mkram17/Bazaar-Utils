package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Overrides the discriminator key emitted for a leaf subtype of a {@link GenerateDispatchCodec}
 * hierarchy. Defaults to lower {@code snake_case} of the simple class name.
 */
@NullMarked
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface CodecKey {
    String value();
}
