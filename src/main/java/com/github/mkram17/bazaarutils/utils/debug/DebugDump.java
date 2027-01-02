package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers a {@link DebugDumpEntry} field or factory method with {@code DebugDumps}. */
@NullMarked
@BazaarUtilsBinding(contract = DebugDumpEntry.class)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
@Retention(RetentionPolicy.CLASS)
public @interface DebugDump {
    InitPhase phase() default InitPhase.MAIN;

    int priority() default 0;
}
