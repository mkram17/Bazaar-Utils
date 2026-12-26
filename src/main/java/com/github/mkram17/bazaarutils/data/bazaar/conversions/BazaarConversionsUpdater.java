package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.annotations.modules.PreInitModule;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.Scanner;
import java.util.concurrent.CompletableFuture;

/**
 * Manages the lifecycle of the locally-cached bazaar-resources.json file.
 */
@PreInitModule
public final class BazaarConversionsUpdater extends BUListener {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarConversionsUpdater.class);

    @DeveloperTool
    public static final DebugToggle DISABLE_AUTO_UPDATES = DeveloperTools.toggle(
            "resources/disable_auto_updates",
            "Disables automatic resource/conversions updates on startup."
    );

    private static final Path MOD_CONFIG_DIR =
            FabricLoader.getInstance().getConfigDir().resolve(BazaarUtils.MOD_ID);

    private static final Path LOCAL_RESOURCES_PATH =
            MOD_CONFIG_DIR.resolve("bazaar-resources.json");
    private static final Identifier BUNDLED_RESOURCES_ID =
            Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "bazaar-resources.json");
    private static final String BUNDLED_CLASSPATH =
            "/assets/" + BazaarUtils.MOD_ID + "/bazaar-resources.json";
    private static final String GITHUB_API_URL =
            "https://api.github.com/repos/mkram17/Skyblock-Bazaar-Conversions/contents/conversionupdating/bazaar-conversions.json?ref=main";

    public BazaarConversionsUpdater() {}

    public static boolean isAutoUpdatesDisabled() {
        return DISABLE_AUTO_UPDATES.get();
    }

    @Override
    protected void registerFabricEvents() {
        ClientLifecycleEvents.CLIENT_STARTED.register(BazaarConversionsUpdater::initialize);
    }

    private static void initialize(@NotNull Minecraft client) {
        LOG.info("Initialising — local path={}", ErrorReport.sanitizePath(LOCAL_RESOURCES_PATH));

        // Read bundled resources on the client thread before going async so startup never blocks on the client executor.
        Optional<byte[]> prefetchedBundled = !Files.exists(LOCAL_RESOURCES_PATH)
                ? readBundledBytesSafely(client)
                : Optional.empty();

        CompletableFuture<Void> setup = CompletableFuture.runAsync(() -> {
            try {
                if (!Files.exists(MOD_CONFIG_DIR)) {
                    Files.createDirectories(MOD_CONFIG_DIR);
                }
                copyBundledIfMissing(prefetchedBundled);
            } catch (IOException exception) {
                PlayerChat.error(
                        LOG,
                        "bazaar-conversions-init",
                        "Failed to initialize resource manager",
                        exception,
                        ErrorReport.create().field("path", ErrorReport.sanitizePath(LOCAL_RESOURCES_PATH)));
            }
        });

        if (!isAutoUpdatesDisabled()) {
            setup = setup.thenCompose(ignored -> checkForUpdates(false));
        }

        setup.thenRun(BazaarConversions::ensureLoaded);
    }

    /**
     * Checks GitHub for a newer version of the resources file.
     *
     * @param manual {@code true} when triggered by the player (e.g. {@code /bu updateresources});
     *               shows chat feedback and errors. {@code false} for the silent startup check.
     */
    public static @NotNull CompletableFuture<Void> checkForUpdates(boolean manual) {
        return CompletableFuture.runAsync(() -> {
            try {
                URL url = new URI(GITHUB_API_URL).toURL();
                HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setRequestProperty("Accept", "application/vnd.github.v3+json");

                int statusCode = connection.getResponseCode();
                if (statusCode != 200) {
                    if (manual) {
                        PlayerChat.error(
                                LOG,
                                "bazaar-conversions-update",
                                "Failed to check for resource updates (HTTP " + statusCode + ")",
                                ErrorReport.create().field("url", GITHUB_API_URL).field("statusCode", statusCode));
                    } else {
                        LOG.warn("GitHub API responded with code {} — skipping update check", statusCode);
                    }

                    return;
                }

                try (Scanner scanner = new Scanner(connection.getInputStream(), StandardCharsets.UTF_8)) {
                    String responseBody = scanner.useDelimiter("\\A").next();
                    JsonObject json = JsonParser.parseString(responseBody).getAsJsonObject();
                    String latestSha = json.get("sha").getAsString();
                    String downloadUrl = json.get("download_url").getAsString();

                    if (!latestSha.equals(MetadataConfig.RESOURCES_SHA)) {
                        LOG.info("Resource update available — downloading (sha={})", latestSha);
                        if (manual) PlayerChat.info("New resources found, downloading...");

                        downloadAndReplace(downloadUrl, latestSha, manual);
                    } else {
                        LOG.debug("Resources up to date (sha={})", latestSha);
                        if (manual) PlayerChat.info("Resources are already up-to-date.");
                    }
                }
            } catch (Exception exception) {
                if (manual) {
                    PlayerChat.error(
                            LOG,
                            "bazaar-conversions-update",
                            "Failed to check for resource updates",
                            exception,
                            ErrorReport.create().field("url", GITHUB_API_URL));
                } else {
                    LOG.warn("Failed to check for resource updates", exception);
                }
            }
        });
    }

    private static void copyBundledIfMissing(@NotNull Optional<byte[]> bundled) throws IOException {
        if (Files.exists(LOCAL_RESOURCES_PATH)) return;
        LOG.info("Local resources file not found — copying from bundled resources");

        if (bundled.isPresent()) {
            Files.write(LOCAL_RESOURCES_PATH, bundled.get());
            // SHA unknown for bundled file — force update check on next run
            scheduleMetadataSave("");
        } else {
            PlayerChat.error(
                    LOG,
                    "bazaar-conversions-bundled",
                    "Could not find bundled bazaar-resources.json — mod installation may be corrupted",
                    ErrorReport.create().field("path", ErrorReport.sanitizePath(LOCAL_RESOURCES_PATH)));
        }
    }

    private static void downloadAndReplace(@NotNull String downloadUrl, @NotNull String latestSha, boolean manual) {
        Path tempPath = LOCAL_RESOURCES_PATH.resolveSibling("bazaar-resources.json.tmp");

        try (InputStream in = new URI(downloadUrl).toURL().openStream()) {
            Files.copy(in, tempPath, StandardCopyOption.REPLACE_EXISTING);

            JsonObject parsed = JsonParser.parseString(Files.readString(tempPath, StandardCharsets.UTF_8)).getAsJsonObject();
            if (parsed.isEmpty()) {
                throw new IOException("Downloaded bazaar-resources.json is empty");
            }

            try {
                Files.move(tempPath, LOCAL_RESOURCES_PATH,
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempPath, LOCAL_RESOURCES_PATH, StandardCopyOption.REPLACE_EXISTING);
            }

            scheduleMetadataSave(latestSha);

            BazaarConversions.load(parsed);

            LOG.info("Resources updated successfully — sha={}", latestSha);
            if (manual) PlayerChat.info("Successfully updated Bazaar resources!");
        } catch (Exception exception) {
            if (manual) {
                PlayerChat.error(
                        LOG,
                        "bazaar-conversions-download",
                        "Failed to download resource update",
                        exception,
                        ErrorReport.create().field("url", downloadUrl).field("sha", latestSha));
            } else {
                LOG.warn("Failed to download resource update", exception);
            }
            try {
                Files.deleteIfExists(tempPath);
            } catch (IOException ex) {
                LOG.warn("Failed to delete temporary resource file — path={}", ErrorReport.sanitizePath(tempPath), ex);
            }
        }
    }

    /**
     * Reads the local resources file, falling back to the bundled copy on failure.
     *
     * @return parsed {@link JsonObject}, never null (empty object as last resort)
     */
    static @NotNull JsonObject readResourceJson() {
        try {
            return JsonParser.parseString(Files.readString(LOCAL_RESOURCES_PATH, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception exception) {
            LOG.warn("Could not read local bazaar-resources.json — falling back to bundled", exception);
        }

        try {
            Minecraft client = Minecraft.getInstance();
            Optional<byte[]> bundled = client.isSameThread()
                    ? readBundledBytesOnClientThread(client)
                    : readBundledClasspathBytes();

            if (bundled.isPresent()) {
                return JsonParser.parseString(new String(bundled.get(), StandardCharsets.UTF_8)).getAsJsonObject();
            }
        } catch (Exception ex) {
            PlayerChat.error(
                    LOG,
                    "bazaar-conversions-read",
                    "Failed to read resource file and bundled fallback also failed",
                    ex,
                    ErrorReport.create().field("path", ErrorReport.sanitizePath(LOCAL_RESOURCES_PATH)));
        }

        return new JsonObject();
    }

    private static @NotNull Optional<byte[]> readBundledBytesSafely(@NotNull Minecraft client) {
        try {
            return readBundledBytesOnClientThread(client);
        } catch (IOException exception) {
            LOG.warn("Failed to read bundled bazaar-resources.json from resource manager", exception);
            return Optional.empty();
        }
    }

    private static @NotNull Optional<byte[]> readBundledBytesOnClientThread(@NotNull Minecraft client) throws IOException {
        Optional<Resource> resource = client.getResourceManager().getResource(BUNDLED_RESOURCES_ID);
        if (resource.isEmpty()) return Optional.empty();

        try (InputStream in = resource.get().open()) {
            return Optional.of(in.readAllBytes());
        }
    }

    private static @NotNull Optional<byte[]> readBundledClasspathBytes() throws IOException {
        try (InputStream in = BazaarConversionsUpdater.class.getResourceAsStream(BUNDLED_CLASSPATH)) {
            return in != null ? Optional.of(in.readAllBytes()) : Optional.empty();
        }
    }

    private static void scheduleMetadataSave(@NotNull String resourcesSha) {
        Minecraft client = Minecraft.getInstance();
        if (client.isSameThread()) {
            MetadataConfig.RESOURCES_SHA = resourcesSha;
            ConfigUtil.scheduleConfigSave();
        } else {
            client.execute(() -> {
                MetadataConfig.RESOURCES_SHA = resourcesSha;
                ConfigUtil.scheduleConfigSave();
            });
        }
    }
}
