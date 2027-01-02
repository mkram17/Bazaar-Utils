package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers an {@link AbstractItemModifier} class, field, or factory method with {@code ItemModifiers}. */
@NullMarked
@BazaarUtilsBinding(contract = AbstractItemModifier.class)
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
public @interface ItemModifier {
    int priority() default 0;
}
