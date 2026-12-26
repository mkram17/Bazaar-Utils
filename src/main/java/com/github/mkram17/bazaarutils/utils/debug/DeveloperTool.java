package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.utils.annotations.autoregistration.AutoCollect;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Registers a {@code DebugEntry} field with {@code DeveloperTools} during pre-init. */
@AutoCollect("DeveloperTools")
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.FIELD)
public @interface DeveloperTool {}
