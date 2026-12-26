package com.github.mkram17.bazaarutils.utils.update.source;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.UpdateReleaseSource;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.SemanticVersion;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Primary update source backed by Modrinth API v2.
 */
@UpdateReleaseSource.UpdateSource(priority = Priority.HIGH)
public final class ModrinthReleaseSource implements UpdateReleaseSource {
    public static final String PROJECT_ID = "c4u7nzUZ";
    public static final String PROJECT_SLUG = "bazaar-utils";

    private static final String API_BASE = "https://api.modrinth.com/v2/project/" + PROJECT_ID + "/version";
    private static final String PAGE_BASE = "https://modrinth.com/mod/" + PROJECT_SLUG + "/version/";

    private final @NotNull UpdateHttpClient httpClient;

    public ModrinthReleaseSource(@NotNull UpdateHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public @NotNull UpdateRelease.SourceId id() {
        return UpdateRelease.SourceId.MODRINTH;
    }

    @Override
    public @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion minecraftVersion) {
        String loadersParam = URLEncoder.encode("[\"fabric\"]", StandardCharsets.UTF_8);
        String gameVersionsParam = URLEncoder.encode(
                "[\"" + minecraftVersion.getFriendlyString() + "\"]",
                StandardCharsets.UTF_8
        );
        URI uri = URI.create(API_BASE
                + "?loaders=" + loadersParam
                + "&game_versions=" + gameVersionsParam
                + "&include_changelog=false");

        return httpClient.getJson(uri, Map.of("Accept", "application/json"))
                .thenApply(ModrinthReleaseSource::parseReleases);
    }

    static @NotNull List<UpdateRelease> parseReleases(@NotNull String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonArray()) {
            return List.of();
        }

        List<UpdateRelease> releases = new ArrayList<>();
        for (JsonElement element : root.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                continue;
            }
            parseSingleRelease(element.getAsJsonObject()).ifPresent(releases::add);
        }
        return List.copyOf(releases);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static @NotNull Optional<UpdateRelease> parseSingleRelease(@NotNull JsonObject obj) {
        String id = getString(obj, "id");
        String versionNumber = getString(obj, "version_number");
        if (id == null || id.isBlank() || versionNumber == null || versionNumber.isBlank()) {
            return Optional.empty();
        }

        Optional<SemanticVersion> parsedVersion = VersionSupport.parseModVersion(versionNumber);
        if (parsedVersion.isEmpty()) {
            return Optional.empty();
        }

        SemanticVersion version = parsedVersion.get();
        UpdateChannel.Tier tier = UpdateChannel.Tier.fromModrinthType(getString(obj, "version_type"), version);
        String displayName = getString(obj, "name");
        if (displayName == null || displayName.isBlank()) {
            displayName = "Bazaar Utils " + version.getFriendlyString();
        }

        Set<SemanticVersion> gameVersions = parseGameVersions(obj);
        if (gameVersions.isEmpty()) {
            return Optional.empty();
        }

        URI pageUrl = parseUri(PAGE_BASE + id);
        if (pageUrl == null) {
            return Optional.empty();
        }

        UpdateRelease.Artifact artifact = parsePrimaryArtifact(obj);

        return Optional.of(new UpdateRelease(
                UpdateRelease.SourceId.MODRINTH,
                version,
                displayName,
                tier,
                gameVersions,
                pageUrl,
                artifact
        ));
    }

    private static @NotNull Set<SemanticVersion> parseGameVersions(@NotNull JsonObject obj) {
        if (!obj.has("game_versions") || !obj.get("game_versions").isJsonArray()) {
            return Set.of();
        }
        Set<SemanticVersion> versions = new LinkedHashSet<>();
        for (JsonElement element : obj.getAsJsonArray("game_versions")) {
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                VersionSupport.parseMinecraftVersion(element.getAsString()).ifPresent(versions::add);
            }
        }
        return versions;
    }

    private static @Nullable UpdateRelease.Artifact parsePrimaryArtifact(@NotNull JsonObject obj) {
        if (!obj.has("files") || !obj.get("files").isJsonArray()) {
            return null;
        }
        JsonArray files = obj.getAsJsonArray("files");
        JsonObject fallback = null;

        for (JsonElement element : files) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject file = element.getAsJsonObject();
            String fileName = getString(file, "filename");
            String url = getString(file, "url");
            if (!VersionSupport.isPrimaryModJar(fileName) || url == null || url.isBlank()) {
                continue;
            }
            boolean isPrimary = file.has("primary")
                    && file.get("primary").isJsonPrimitive()
                    && file.get("primary").getAsBoolean();
            if (isPrimary) {
                return toArtifact(file, fileName, url);
            }
            if (fallback == null) {
                fallback = file;
            }
        }

        if (fallback == null) {
            return null;
        }
        String fileName = getString(fallback, "filename");
        String url = getString(fallback, "url");
        return (fileName != null && url != null) ? toArtifact(fallback, fileName, url) : null;
    }

    private static @Nullable UpdateRelease.Artifact toArtifact(
            @NotNull JsonObject file,
            @NotNull String fileName,
            @NotNull String url
    ) {
        URI downloadUri = parseUri(url);
        if (downloadUri == null) {
            return null;
        }
        UpdateRelease.Digest digest = null;
        if (file.has("hashes") && file.get("hashes").isJsonObject()) {
            JsonObject hashes = file.getAsJsonObject("hashes");
            String sha512 = getString(hashes, "sha512");
            if (sha512 != null && !sha512.isBlank()) {
                digest = new UpdateRelease.Digest(UpdateRelease.Algorithm.SHA_512, sha512.trim());
            } else {
                String sha256 = getString(hashes, "sha256");
                if (sha256 != null && !sha256.isBlank()) {
                    digest = new UpdateRelease.Digest(UpdateRelease.Algorithm.SHA_256, sha256.trim());
                }
            }
        }
        long size = file.has("size") && file.get("size").isJsonPrimitive()
                ? file.get("size").getAsLong()
                : -1L;

        return new UpdateRelease.Artifact(fileName.trim(), downloadUri, digest, size);
    }

    private static @Nullable String getString(@NotNull JsonObject obj, @NotNull String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    private static @Nullable URI parseUri(@NotNull String raw) {
        try {
            return URI.create(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
