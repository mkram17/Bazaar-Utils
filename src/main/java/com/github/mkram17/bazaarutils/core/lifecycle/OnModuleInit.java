package com.github.mkram17.bazaarutils.core.lifecycle;

/** Called once during module activation before this module's EventBus subscriptions are registered. */
@FunctionalInterface
public interface OnModuleInit {
    void onModuleInit();
}
