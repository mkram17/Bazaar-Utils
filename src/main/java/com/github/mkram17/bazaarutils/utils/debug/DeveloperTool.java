package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugEntry;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers a {@link DebugEntry} field or factory method with {@link DeveloperTools#registerAll(java.util.List)} during {@link InitPhase#PRE_INIT}. */
@NullMarked
@BazaarUtilsBinding(phase = InitPhase.PRE_INIT, contract = DebugEntry.class)
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.FIELD, ElementType.METHOD})
public @interface DeveloperTool {
    int priority() default 0;
}
