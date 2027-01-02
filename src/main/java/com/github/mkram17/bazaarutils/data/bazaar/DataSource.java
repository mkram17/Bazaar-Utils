package com.github.mkram17.bazaarutils.data.bazaar;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a {@link BazaarDataSource} implementation contributing Bazaar data to {@link BazaarDataRegistry}. */
@NullMarked
@BazaarUtilsBinding(contract = BazaarDataSource.class)
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface DataSource {
    int priority() default 0;
}
