package com.github.mkram17.bazaarutils.api;

/**
 * Registration context passed to each {@link BazaarUtilsExtension} during late initialization.
 *
 * <p>Callbacks registered via {@link #onClientReady(Runnable)} are only kept if
 * {@link BazaarUtilsExtension#onRegister(BazaarExtensionContext)} completes normally.
 */
public interface BazaarExtensionContext {
    /** The Fabric mod ID declaring this extension entrypoint. */
    String modId();

    /**
     * Validates and qualifies {@code path} under this extension's {@link #modId()},
     * returning a canonical {@code "modid:path"} identifier string.
     */
    String qualifyId(String path);

    /** Registers a callback to execute once the Minecraft client has finished starting. */
    void onClientReady(Runnable callback);
}
