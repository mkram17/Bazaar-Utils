package com.github.mkram17.bazaarutils.api.v1;

import org.jetbrains.annotations.ApiStatus;
import org.jspecify.annotations.NullMarked;

/**
 * Registration context passed to each {@link BazaarUtilsExtension} during late initialization.
 *
 * <p>Callbacks registered via {@link #onClientReady(Runnable)} and
 * {@link #onClientStopping(Runnable)} are only kept if
 * {@link BazaarUtilsExtension#onRegister(BazaarUtilsExtensionContext)} completes normally.
 */
@NullMarked
@ApiStatus.NonExtendable
public interface BazaarUtilsExtensionContext {
    /** The Fabric mod ID declaring this extension entrypoint. */
    String modId();

    /**
     * Validates and qualifies {@code path} under this extension's {@link #modId()},
     * returning a canonical {@code "modid:path"} identifier string.
     *
     * @throws IllegalArgumentException if {@code path} is null, empty, or contains invalid identifier characters
     */
    String qualifyId(String path);

    /** Registers a callback to execute once the Minecraft client has finished starting. */
    void onClientReady(Runnable callback);

    /** Registers a callback to execute when the Minecraft client begins stopping (reverse registration order). */
    void onClientStopping(Runnable callback);
}
