package com.github.mkram17.bazaarutils.utils.codecs.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Generates a companion {@code <Type>Codec} class with a {@code Codec.STRING.partialDispatch(...)}
 * codec in the same package.
 *
 * <p>When {@link #subtypes()} is empty, the target must be a {@code sealed interface} or
 * {@code sealed abstract class} and all concrete leaf subtypes are discovered exhaustively from
 * {@code permits}. When non-empty, the listed subtypes are used explicitly (allowing non-sealed or
 * cross-package hierarchies).
 */
@NullMarked
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface GenerateDispatchCodec {
    /** JSON discriminator property name. */
    String field() default "type";

    /** Optional explicit concrete subtypes for non-sealed or cross-package dispatch hierarchies. */
    Class<?>[] subtypes() default {};
}
