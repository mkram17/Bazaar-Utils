package com.github.mkram17.bazaarutils.commands;

import com.github.mkram17.bazaarutils.core.module.BazaarUtilsBinding;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Registers a {@link BazaarUtilsCommand} implementation with {@link RootCommand} and {@link HelpCommand}.
 * Kept at {@link RetentionPolicy#RUNTIME} so {@link BazaarUtilsCommand#parentCommand()} reads {@link #parent()} directly.
 */
@NullMarked
@BazaarUtilsBinding(contract = BazaarUtilsCommand.class)
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface Command {
    Class<? extends BazaarUtilsCommand> parent() default BazaarUtilsCommand.class;

    InitPhase phase() default InitPhase.MAIN;

    int priority() default 0;
}
