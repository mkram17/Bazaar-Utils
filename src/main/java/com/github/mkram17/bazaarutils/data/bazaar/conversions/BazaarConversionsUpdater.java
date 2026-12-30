package com.github.mkram17.bazaarutils.data.bazaar.conversions;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BazaarUtilsConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.module.InitPhase;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.FileIO;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Manages the lifecycle of the locally-cached bazaar-resources.json file.
 */
@NullMarked
@BazaarUtilsModule(phase = InitPhase.PRE_INIT)
public final class BazaarConversionsUpdater implements OnModuleInit {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BazaarConversionsUpdater.class);

    private static final ErrorSource.Scope ERRORS = ErrorSource.scope("data/conversions/updater");

    private static final Duration HTTP_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration HTTP_REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(HTTP_CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @DeveloperTool
    public static final DebugToggle DISABLE_AUTO_UPDATES = DeveloperTools.toggle(
            "resources/disable_auto_updates",
            "Disables automatic resource/conversions updates on startup."
    );

    public static boolean isAutoUpdatesDisabled() {
        return DISABLE_AUTO_UPDATES.get();
    }

    private static final Path MOD_CONFIG_DIR = FabricEnvironment.getModConfigDir();

    private static final Path LOCAL_RESOURCES_PATH = MOD_CONFIG_DIR.resolve("bazaar-resources.json");
    private static final Identifier BUNDLED_RESOURCES_ID = Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "bazaar-resources.json");
    private static final String BUNDLED_CLASSPATH = "/assets/" + BazaarUtils.MOD_ID + "/bazaar-resources.json";
    private static final String GITHUB_API_URL = "https://api.github.com/repos/mkram17/Skyblock-Bazaar-Conversions/contents/conversionupdating/bazaar-conversions.json?ref=main";

    @Override
    public void onModuleInit() {
        LOG.info("Initialising — local path={}", LOCAL_RESOURCES_PATH);

        CompletableFuture<@Nullable Void> setup = CompletableFuture.runAsync(() -> {
            try {
                FileIO.ensureDirectory(MOD_CONFIG_DIR);

                if (!Files.exists(LOCAL_RESOURCES_PATH)) {
                    copyBundledIfMissing(readBundledClasspathBytes());
                }
            } catch (IOException exception) {
                PlayerChat.error(
                        LOG,
                        ERRORS.of("init"),
                        "Failed to initialize resource manager",
                        exception,
                        ErrorReport.create().field("path", LOCAL_RESOURCES_PATH));
            }
        }, BazaarUtilsWorkerExecutor.io());

        if (!isAutoUpdatesDisabled()) {
            setup = setup.thenCompose(ignored -> checkForUpdates(false));
        }

        setup.thenRunAsync(BazaarConversions::ensureLoaded, BazaarUtilsWorkerExecutor.io());
    }

    /**
     * Checks GitHub for a newer version of the resources file.
     *
     * @param manual {@code true} when triggered by the player (e.g. {@code /bu updateresources});
     *               shows chat feedback and errors. {@code false} for the silent startup check.
     */
    public static CompletableFuture<@Nullable Void> checkForUpdates(boolean manual) {
        String currentSha = MetadataConfig.RESOURCES_SHA;

        return CompletableFuture.runAsync(() -> {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(GITHUB_API_URL))
                        .timeout(HTTP_REQUEST_TIMEOUT)
                        .header("Accept", "application/vnd.github.v3+json")
                        .GET()
                        .build();

                HttpResponse<String> response = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                int statusCode = response.statusCode();
                if (statusCode != 200) {
                    if (manual) {
                        PlayerChat.error(
                                LOG,
                                ERRORS.of("check"),
                                "Failed to check for resource updates (HTTP " + statusCode + ")",
                                ErrorReport.create().field("url", GITHUB_API_URL).field("statusCode", statusCode));
                    } else {
                        LOG.warn("GitHub API responded with code {} — skipping update check", statusCode);
                    }

                    return;
                }

                JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                JsonElement shaElement = json.get("sha");
                JsonElement downloadUrlElement = json.get("download_url");
                if (shaElement == null || !shaElement.isJsonPrimitive()
                        || downloadUrlElement == null || !downloadUrlElement.isJsonPrimitive()) {
                    throw new IOException("GitHub API response missing expected 'sha' or 'download_url' fields");
                }

                String latestSha = shaElement.getAsString();
                String downloadUrl = downloadUrlElement.getAsString();

                if (!latestSha.equals(currentSha)) {
                    if (manual) {
                        PlayerChat.info("New resources found, downloading...");
                    }

                    LOG.info("Resource update available — downloading (sha={})", latestSha);

                    downloadAndReplace(downloadUrl, latestSha, manual);
                } else {
                    if (manual) {
                        PlayerChat.info("Resources are already up-to-date.");
                    }

                    LOG.debug("Resources up to date (sha={})", latestSha);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                LOG.warn("Interrupted while checking for resource updates", interrupted);
            } catch (Exception exception) {
                if (manual) {
                    PlayerChat.error(
                            LOG,
                            ERRORS.of("check"),
                            "Failed to check for resource updates",
                            exception,
                            ErrorReport.create().field("url", GITHUB_API_URL));
                } else {
                    LOG.warn("Failed to check for resource updates", exception);
                }
            }
        }, BazaarUtilsWorkerExecutor.io());
    }

    private static void copyBundledIfMissing(Optional<byte[]> bundled) throws IOException {
        if (Files.exists(LOCAL_RESOURCES_PATH)) return;
        LOG.info("Local resources file not found — copying from bundled resources");

        if (bundled.isPresent()) {
            FileIO.writeStringAtomic(LOCAL_RESOURCES_PATH, new String(bundled.get(), StandardCharsets.UTF_8));

            // SHA unknown for bundled file — force update check on next run
            scheduleMetadataSave("");
        } else {
            PlayerChat.error(
                    LOG,
                    ERRORS.of("bundled_missing"),
                    "Could not find bundled bazaar-resources.json — mod installation may be corrupted",
                    ErrorReport.create().field("path", LOCAL_RESOURCES_PATH));
        }
    }

    private static void downloadAndReplace(String downloadUrl, String latestSha, boolean manual) {
        try {
            HttpRequest downloadRequest = HttpRequest.newBuilder(URI.create(downloadUrl))
                    .timeout(HTTP_REQUEST_TIMEOUT)
                    .GET()
                    .build();

            HttpResponse<String> response = HTTP_CLIENT.send(
                    downloadRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " downloading " + downloadUrl);
            }

            String payload = response.body();
            JsonObject parsed = JsonParser.parseString(payload).getAsJsonObject();
            if (parsed.isEmpty()) {
                throw new IOException("Downloaded bazaar-resources.json is empty");
            }

            FileIO.writeStringAtomic(LOCAL_RESOURCES_PATH, payload);
            scheduleMetadataSave(latestSha);
            BazaarConversions.load(parsed);

            if (manual) {
                PlayerChat.info("Successfully updated Bazaar resources!");
            }

            LOG.info("Resources updated successfully — sha={}", latestSha);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while downloading resource update", interrupted);
        } catch (Exception exception) {
            if (manual) {
                PlayerChat.error(
                        LOG,
                        ERRORS.of("download"),
                        "Failed to download resource update",
                        exception,
                        ErrorReport.create().field("url", downloadUrl).field("sha", latestSha));
            } else {
                LOG.warn("Failed to download resource update", exception);
            }
        }
    }

    /**
     * Reads the local resources file, falling back to the bundled copy on failure.
     *
     * @return parsed {@link JsonObject}, never null (empty object as last resort)
     */
    static JsonObject readResourceJson() {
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
                    ERRORS.of("read"),
                    "Failed to read resource file and bundled fallback also failed",
                    ex,
                    ErrorReport.create().field("path", LOCAL_RESOURCES_PATH));
        }

        return new JsonObject();
    }

    private static Optional<byte[]> readBundledBytesOnClientThread(Minecraft client) throws IOException {
        Optional<Resource> resource = client.getResourceManager().getResource(BUNDLED_RESOURCES_ID);
        if (resource.isEmpty()) return Optional.empty();

        try (InputStream in = resource.get().open()) {
            return Optional.of(in.readAllBytes());
        }
    }

    private static Optional<byte[]> readBundledClasspathBytes() throws IOException {
        try (InputStream in = BazaarConversionsUpdater.class.getResourceAsStream(BUNDLED_CLASSPATH)) {
            return in != null ? Optional.of(in.readAllBytes()) : Optional.empty();
        }
    }

    private static void scheduleMetadataSave(String resourcesSha) {
        MetadataConfig.RESOURCES_SHA = resourcesSha;

        Minecraft client = Minecraft.getInstance();
        if (client.isSameThread()) {
            BazaarUtilsConfig.scheduleSave();
        } else {
            client.execute(BazaarUtilsConfig::scheduleSave);
        }
    }
}
