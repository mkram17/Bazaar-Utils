package com.github.mkram17.bazaarutils.misc;

import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.gson.*;
import de.hysky.skyblocker.config.SkyblockerConfig;
import de.hysky.skyblocker.config.SkyblockerConfigManager;
import net.fabricmc.loader.api.FabricLoader;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Writes other mods' settings; REI's JSON rewrite removes comments. */
public class BUCompatibilityHelper {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BUCompatibilityHelper.class);

    private static final String REI_MOD_ID = "roughlyenoughitems";
    public static final String SKYBLOCKER_MOD_ID = "skyblocker";
    private static final String REI_CONFIG_FILENAME = "roughlyenoughitems/config.json5";
    private static final String REI_CONFIG_SECTION = "appearance";
    private static final String REI_CONFIG_FIELD = "horizontalEntriesBoundariesColumns";
    private static final int HORIZONTAL_ENTRIES_BOUNDARIES_COLUMNS_VALUE = 16;
    public static final String FIRMAMENT_MODID = "firmament";

    private static final Gson GSON_WRITER = new GsonBuilder().setPrettyPrinting().create();

    public static void initializePatches(){
        if (FabricLoader.getInstance().isModLoaded(REI_MOD_ID)) {
            LOG.info("REI detected; attempting to modify REI config");
            modifyReiConfigWithGson();
        }
    }

    //TODO use dependency instead of reflection
    private static void modifyReiConfigWithGson() {
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path reiConfigFile = configDir.resolve(REI_CONFIG_FILENAME);
        String sanitizedPath = ErrorReport.sanitizePath(reiConfigFile);

        if (!Files.exists(reiConfigFile)) {
            LOG.warn("Could not find REI config file at {}", sanitizedPath);
            return;
        }

        JsonObject rootObject = null;

        try (BufferedReader reader = Files.newBufferedReader(reiConfigFile, StandardCharsets.UTF_8)) {
            JsonElement rootElement = JsonParser.parseReader(reader);

            if (rootElement.isJsonObject()) {
                rootObject = rootElement.getAsJsonObject();
            } else {
                LOG.warn("REI config root is not a JSON object: {}", sanitizedPath);
                return;
            }

        } catch (JsonSyntaxException e) {
            LOG.warn("Failed to parse REI config file (likely due to non-standard JSON5 features like comments that Gson couldn't handle, or actual syntax errors): {}",
                    sanitizedPath, e);
            return;
        } catch (IOException e) {
            LOG.warn("Failed to read REI config file: {}", sanitizedPath, e);
            return;
        }

        try {
            if (rootObject != null && rootObject.has(REI_CONFIG_SECTION) && rootObject.get(REI_CONFIG_SECTION).isJsonObject()) {
                JsonObject appearanceObject = rootObject.getAsJsonObject(REI_CONFIG_SECTION);

                if (appearanceObject.has(REI_CONFIG_FIELD)) {
                    JsonElement currentValue = appearanceObject.get(REI_CONFIG_FIELD);
                    LOG.debug("Current REI value for '{}.{}': {}", REI_CONFIG_SECTION, REI_CONFIG_FIELD, currentValue);
                } else {
                    LOG.warn("Key '{}.{}' not found in REI config", REI_CONFIG_SECTION, REI_CONFIG_FIELD);
                }

                appearanceObject.addProperty(REI_CONFIG_FIELD, HORIZONTAL_ENTRIES_BOUNDARIES_COLUMNS_VALUE);
                LOG.info("Set REI value for '{}.{}' to {}", REI_CONFIG_SECTION, REI_CONFIG_FIELD, HORIZONTAL_ENTRIES_BOUNDARIES_COLUMNS_VALUE);

            } else {
                LOG.warn("REI config structure unexpected; missing '{}' object", REI_CONFIG_SECTION);
                return;
            }
        } catch (Exception e) {
            LOG.warn("Error modifying REI JSON structure in memory", e);
            return;
        }

        try (BufferedWriter writer = Files.newBufferedWriter(reiConfigFile, StandardCharsets.UTF_8)) {
            GSON_WRITER.toJson(rootObject, writer);
            LOG.info("Saved modified REI config (comments removed): {}", sanitizedPath);
        } catch (IOException e) {
            LOG.warn("Failed to write modified REI config file: {}", sanitizedPath, e);
        }
    }

    public static boolean isSkyblockerLoaded() {
        return FabricLoader.getInstance().isModLoaded(SKYBLOCKER_MOD_ID);
    }
    //true == success, false == failure

    public static void setSkyblockerBazaarOverlayValue(boolean enabled) {
        if (!isSkyblockerLoaded()) {
            LOG.debug("Skyblocker not loaded, cannot change its config");
            return;
        }
        if (enabled) {
            if (isSkyblockerBazaarOverlayEnabled()) {
                LOG.debug("Skyblocker Bazaar Overlay already enabled");
                return;
            }
            tryEnableSkyblockerBazaarOverlay();
        } else {
            if (!isSkyblockerBazaarOverlayEnabled()) {
                LOG.debug("Skyblocker Bazaar Overlay already disabled");
                return;
            }
            tryDisableSkyblockerBazaarOverlay();
        }
    }

    public static boolean isSkyblockerBazaarOverlayEnabled() {
        if (!isSkyblockerLoaded()) {
            LOG.debug("Skyblocker not loaded, cannot check its config");
            return false;
        }
        try {
            SkyblockerConfig skyblockerConfig = SkyblockerConfigManager.get();
            return skyblockerConfig.uiAndVisuals.searchOverlay.enableBazaar;
        } catch (NoClassDefFoundError | NoSuchFieldError | Exception e) {
            LOG.warn("Failed to access Skyblocker config setting", e);
            return false;
        }
    }

    private static void tryDisableSkyblockerBazaarOverlay() {
        if (!isSkyblockerLoaded()) {
            LOG.debug("Skyblocker not loaded, cannot change its config");
            return;
        }
        try {
            boolean currentValue = isSkyblockerBazaarOverlayEnabled();
            LOG.debug("Skyblocker Bazaar Overlay current state: {}", currentValue);

            if (currentValue) {
                LOG.debug("Attempting to disable Skyblocker Bazaar Overlay");
                SkyblockerConfigManager.update((config) -> config.uiAndVisuals.searchOverlay.enableBazaar = false);
                LOG.info("Disabled Skyblocker Bazaar search overlay");
            } else {
                LOG.debug("Skyblocker Bazaar Overlay already disabled");
            }
        } catch (NoClassDefFoundError | NoSuchFieldError | Exception e) {
            LOG.warn("Failed to access or modify Skyblocker config setting", e);
        }
    }

    private static void tryEnableSkyblockerBazaarOverlay() {
        if (!FabricLoader.getInstance().isModLoaded(SKYBLOCKER_MOD_ID)) {
            LOG.debug("Skyblocker not loaded, cannot enable its config setting");
            return;
        }
        try {
            if (!isSkyblockerBazaarOverlayEnabled()) {
                LOG.debug("Attempting to enable Skyblocker Bazaar Overlay");
                SkyblockerConfigManager.update(config -> config.uiAndVisuals.searchOverlay.enableBazaar = true);
                LOG.info("Enabled Skyblocker Bazaar search overlay");
            } else {
                LOG.debug("Skyblocker Bazaar Overlay already enabled");
            }
        } catch (NoClassDefFoundError | NoSuchFieldError | Exception e) {
            LOG.warn("Failed to access or modify Skyblocker config setting (enable attempt)", e);
        }
    }
}
