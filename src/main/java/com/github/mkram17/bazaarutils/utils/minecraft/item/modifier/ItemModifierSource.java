package com.github.mkram17.bazaarutils.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Collection;

/**
 * Supplies runtime-varying {@link AbstractItemModifier}s (such as config-backed helper lists)
 * to {@code ItemModifiers}. Advancing {@link #getGeneration()} invalidates the cached
 * priority-sorted modifier snapshot; while tokens are unchanged, lookups are zero-allocation.
 */
@NullMarked
public interface ItemModifierSource extends GenerationKeyed {
    Collection<? extends AbstractItemModifier> activeModifiers();

    /** Registers an {@link ItemModifierSource} class, field, or factory method with {@code ItemModifiers}. */
    @BazaarUtilsBinding(contract = ItemModifierSource.class)
    @Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
    @Retention(RetentionPolicy.CLASS)
    @interface Provider {}
}
