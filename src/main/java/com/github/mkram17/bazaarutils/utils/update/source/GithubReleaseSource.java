package com.github.mkram17.bazaarutils.utils.update.source;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.UpdateReleaseSource;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.SemanticVersion;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Failover update source backed by GitHub Releases API.
 * Supports both unified multi-MC SemVer releases ({@code v1.0.0} with {@code -mc<ver>.jar} assets)
 * and legacy per-MC releases ({@code v0.6.2-beta.5+mc26.2} with {@code +mc}/{@code .mc} asset names).
 */
@UpdateReleaseSource.UpdateSource(priority = Priority.LOW)
public final class GithubReleaseSource implements UpdateReleaseSource {
    private static final String RELEASES_URL = "https://api.github.com/repos/mkram17/Bazaar-Utils/releases?per_page=50";
    private static final Map<String, String> HEADERS = Map.of(
            "Accept", "application/vnd.github+json",
            "X-GitHub-Api-Version", "2022-11-28"
    );

    private final @NotNull UpdateHttpClient httpClient;

    public GithubReleaseSource(@NotNull UpdateHttpClient httpClient) {
        this.httpClient = httpClient;
    }

    @Override
    public @NotNull UpdateRelease.SourceId id() {
        return UpdateRelease.SourceId.GITHUB;
    }

    @Override
    public @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion minecraftVersion) {
        return httpClient.getJson(URI.create(RELEASES_URL), HEADERS)
                .thenApply(GithubReleaseSource::parseReleases);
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
            parseSingleRelease(element.getAsJsonObject(), releases);
        }
        return List.copyOf(releases);
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static void parseSingleRelease(@NotNull JsonObject obj, @NotNull List<UpdateRelease> out) {
        if (getBoolean(obj, "draft")) {
            return;
        }

        String tagName = getString(obj, "tag_name");
        if (tagName == null || tagName.isBlank()) {
            return;
        }

        Optional<SemanticVersion> parsedVersion = VersionSupport.parseModVersion(tagName);
        if (parsedVersion.isEmpty()) {
            return;
        }

        SemanticVersion version = parsedVersion.get();
        UpdateChannel.Tier tier = UpdateChannel.Tier.fromGithubRelease(version, getBoolean(obj, "prerelease"));
        String displayName = getString(obj, "name");
        if (displayName == null || displayName.isBlank()) {
            displayName = tagName;
        }

        String htmlUrl = getString(obj, "html_url");
        URI pageUrl = htmlUrl != null ? parseUri(htmlUrl) : null;
        if (pageUrl == null) {
            return;
        }

        if (!obj.has("assets") || !obj.get("assets").isJsonArray()) {
            return;
        }

        Optional<SemanticVersion> tagMcVersion = VersionSupport.extractMcVersionFromBuildKey(version);
        for (JsonElement assetElement : obj.getAsJsonArray("assets")) {
            if (!assetElement.isJsonObject()) {
                continue;
            }
            JsonObject asset = assetElement.getAsJsonObject();
            String assetName = getString(asset, "name");
            String downloadUrl = getString(asset, "browser_download_url");
            if (!VersionSupport.isPrimaryModJar(assetName) || downloadUrl == null || downloadUrl.isBlank()) {
                continue;
            }

            Optional<SemanticVersion> assetMc = VersionSupport.extractMcVersionFromAssetName(assetName)
                    .or(() -> tagMcVersion);
            if (assetMc.isEmpty()) {
                continue;
            }

            URI downloadUri = parseUri(downloadUrl);
            if (downloadUri == null) {
                continue;
            }

            UpdateRelease.Digest digest = parseDigest(getString(asset, "digest"));
            long size = asset.has("size") && asset.get("size").isJsonPrimitive()
                    ? asset.get("size").getAsLong()
                    : -1L;

            out.add(new UpdateRelease(
                    UpdateRelease.SourceId.GITHUB,
                    version,
                    displayName,
                    tier,
                    Set.of(assetMc.get()),
                    pageUrl,
                    new UpdateRelease.Artifact(assetName.trim(), downloadUri, digest, size)
            ));
        }
    }

    private static @Nullable UpdateRelease.Digest parseDigest(@Nullable String rawDigest) {
        if (rawDigest == null || rawDigest.isBlank()) {
            return null;
        }
        String trimmed = rawDigest.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("sha256:")) {
            String hex = trimmed.substring("sha256:".length()).trim();
            return hex.isEmpty() ? null : new UpdateRelease.Digest(UpdateRelease.Algorithm.SHA_256, hex);
        }
        if (lower.startsWith("sha512:")) {
            String hex = trimmed.substring("sha512:".length()).trim();
            return hex.isEmpty() ? null : new UpdateRelease.Digest(UpdateRelease.Algorithm.SHA_512, hex);
        }
        return null;
    }

    private static @Nullable String getString(@NotNull JsonObject obj, @NotNull String key) {
        if (!obj.has(key) || !obj.get(key).isJsonPrimitive()) {
            return null;
        }
        return obj.get(key).getAsString();
    }

    private static boolean getBoolean(@NotNull JsonObject obj, @NotNull String key) {
        return obj.has(key) && obj.get(key).isJsonPrimitive() && obj.get(key).getAsBoolean();
    }

    private static @Nullable URI parseUri(@NotNull String raw) {
        try {
            return URI.create(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
