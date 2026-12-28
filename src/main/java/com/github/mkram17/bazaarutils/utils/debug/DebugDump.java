package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers a {@link DebugDumpEntry} field or factory method with {@code DebugDumps}. */
@BazaarUtilsBinding(contract = DebugDumpEntry.class)
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
public @interface DebugDump {
    InitPhase phase() default InitPhase.MAIN;

    int priority() default 0;
}
