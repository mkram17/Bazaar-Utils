package com.github.mkram17.bazaarutils.utils.notifications;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers a {@link NotificationBus} delivery channel with {@link com.github.mkram17.bazaarutils.features.notification.NotificationEngine}. */
@NullMarked
@BazaarUtilsBinding(contract = NotificationBus.class)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.CLASS)
public @interface NotificationChannel {
    int priority() default 0;
}
