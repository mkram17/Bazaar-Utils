package com.github.mkram17.bazaarutils.api.v1;

import org.jspecify.annotations.NullMarked;

/**
 * Entrypoint interface for mods extending Bazaar Utils.
 *
 * <p>Register implementations in {@code fabric.mod.json} under
 * {@code "entrypoints": { "bazaarutils:v1": [ "..." ] }}.
 */
@NullMarked
public interface BazaarUtilsExtension {
    String ENTRYPOINT_KEY = "bazaarutils:v1";

    /** Load priority relative to other extensions; lower values run earlier. */
    default int priority() {
        return 0;
    }

    void onRegister(BazaarUtilsExtensionContext context);
}
