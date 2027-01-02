package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marker capability for {@link Source @BazaarDataSource.Source} data sources contributing to {@link BazaarDataRegistry}. */
@NullMarked
public interface BazaarDataSource {
    // ── Nested Types ──────────────────────────────────────────────────────

    /** Marks a {@link BazaarDataSource} implementation contributing Bazaar data to {@link BazaarDataRegistry}. */
    @BazaarUtilsBinding(contract = BazaarDataSource.class)
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.CLASS)
    @interface Source {
        int priority() default 0;
    }
}
