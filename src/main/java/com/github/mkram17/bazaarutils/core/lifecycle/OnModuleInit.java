package com.github.mkram17.bazaarutils.core.lifecycle;

import org.jspecify.annotations.NullMarked;

/** Called once during module activation before this module's EventBus subscriptions are registered. */
@NullMarked
@FunctionalInterface
public interface OnModuleInit {
    void onModuleInit();
}
