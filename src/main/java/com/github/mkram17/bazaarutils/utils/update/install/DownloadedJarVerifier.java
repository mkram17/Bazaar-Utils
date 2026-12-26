package com.github.mkram17.bazaarutils.utils.update.install;

import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.metadata.ModDependency;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.fabricmc.loader.api.metadata.version.VersionComparisonOperator;
import net.fabricmc.loader.impl.metadata.DependencyOverrides;
import net.fabricmc.loader.impl.metadata.LoaderModMetadata;
import net.fabricmc.loader.impl.metadata.ModMetadataParser;
import net.fabricmc.loader.impl.metadata.NestedJarEntry;
import net.fabricmc.loader.impl.metadata.ParseMetadataException;
import net.fabricmc.loader.impl.metadata.VersionOverrides;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Verifies cryptographic digests, Fabric metadata integrity, SemVer progression, and dependency
 * compatibility of a downloaded JAR before any post-exit replacement hook is armed.
 */
public final class DownloadedJarVerifier {
    private static final String FABRIC_MOD_JSON = "fabric.mod.json";
    private static final int HASH_BUFFER_SIZE = 8192;

    private final @NotNull Function<String, Optional<Version>> installedVersionLookup;
    private final @NotNull Path configDir;
    private final boolean devEnvironment;

    public DownloadedJarVerifier() {
        this(
                modId -> FabricLoader.getInstance()
                        .getModContainer(modId)
                        .map(ModContainer::getMetadata)
                        .map(ModMetadata::getVersion),
                FabricLoader.getInstance().getConfigDir(),
                DeveloperTools.IS_DEV
        );
    }

    DownloadedJarVerifier(
            @NotNull Function<String, Optional<Version>> installedVersionLookup,
            @NotNull Path configDir,
            boolean devEnvironment
    ) {
        this.installedVersionLookup = installedVersionLookup;
        this.configDir = configDir;
        this.devEnvironment = devEnvironment;
    }

    public @NotNull Result verify(
            @NotNull Path jarPath,
            @NotNull UpdateRelease release,
            @NotNull VersionSupport.Installation installation,
            @Nullable String computedDigestHex,
            boolean forceOutdated
    ) {
        if (!Files.isRegularFile(jarPath)) {
            return new Result.Invalid("Downloaded JAR file does not exist");
        }

        // 1. Cryptographic digest verification
        UpdateRelease.Digest expectedDigest = release.artifact() != null ? release.artifact().expectedDigest() : null;
        if (expectedDigest != null) {
            String actualHex = computedDigestHex;
            if (actualHex == null || actualHex.isBlank()) {
                try {
                    actualHex = computeDigestHex(jarPath, expectedDigest.algorithm());
                } catch (IOException exception) {
                    return new Result.Invalid("Failed to hash downloaded JAR: " + exception.getMessage());
                }
            }
            if (!expectedDigest.hex().equalsIgnoreCase(actualHex.trim())) {
                return new Result.Invalid("Checksum mismatch (" + expectedDigest.algorithm().jcaName() + ")");
            }
        }

        // 2. Archive & Fabric ModMetadataParser verification
        try (ZipFile zip = new ZipFile(jarPath.toFile())) {
            ZipEntry manifestEntry = zip.getEntry(FABRIC_MOD_JSON);
            if (manifestEntry == null) {
                return new Result.Invalid("Downloaded archive is missing " + FABRIC_MOD_JSON);
            }

            LoaderModMetadata metadata;
            try (InputStream stream = zip.getInputStream(manifestEntry)) {
                metadata = ModMetadataParser.parseMetadata(
                        stream,
                        jarPath.toString(),
                        List.of(),
                        new VersionOverrides(),
                        new DependencyOverrides(configDir),
                        devEnvironment
                );
            } catch (ParseMetadataException exception) {
                return new Result.Invalid("Invalid " + FABRIC_MOD_JSON + ": " + exception.getMessage());
            }

            // 3. Mod ID & SemVer progression
            if (!installation.modId().equals(metadata.getId())) {
                return new Result.Invalid("Unexpected mod id '" + metadata.getId() + "' (expected '" + installation.modId() + "')");
            }

            Optional<SemanticVersion> downloadedVersionOpt = metadata.getVersion() instanceof SemanticVersion semantic
                    ? Optional.of(semantic)
                    : VersionSupport.parseModVersion(metadata.getVersion().getFriendlyString());
            if (downloadedVersionOpt.isEmpty()) {
                return new Result.Invalid("Downloaded mod version is not valid SemVer: " + metadata.getVersion().getFriendlyString());
            }

            SemanticVersion downloadedVersion = downloadedVersionOpt.get();
            if (!VersionComparisonOperator.EQUAL.test(downloadedVersion, release.version())) {
                return new Result.Invalid("JAR version " + downloadedVersion.getFriendlyString()
                        + " does not match expected release " + release.version().getFriendlyString());
            }
            if (!forceOutdated && !VersionSupport.isNewer(downloadedVersion, installation.modVersion())) {
                return new Result.Invalid("Downloaded version " + downloadedVersion.getFriendlyString()
                        + " is not newer than installed " + installation.modVersion().getFriendlyString());
            }

            // 4. Nested jar-in-jar mod IDs satisfied by the downloaded archive itself
            Set<String> bundledModIds = collectBundledModIds(zip, metadata, installation.modId());

            // 5. Fabric ModDependency compatibility (DEPENDS + BREAKS)
            String dependencyError = checkDependencies(metadata, bundledModIds);
            if (dependencyError != null) {
                return new Result.Invalid(dependencyError);
            }

            return new Result.Valid(metadata);
        } catch (IOException exception) {
            return new Result.Invalid("Corrupt or unreadable JAR archive: " + exception.getMessage());
        }
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private @Nullable String checkDependencies(@NotNull ModMetadata metadata, @NotNull Set<String> bundledModIds) {
        for (ModDependency dependency : metadata.getDependencies()) {
            String targetId = dependency.getModId();
            if (dependency.getKind() == ModDependency.Kind.DEPENDS) {
                if (bundledModIds.contains(targetId)) {
                    continue;
                }
                Optional<Version> installed = installedVersionLookup.apply(targetId);
                if (installed.isEmpty()) {
                    return "Missing required dependency: " + targetId + " " + dependency.getVersionRequirements();
                }
                if (!dependency.matches(installed.get())) {
                    return "Incompatible dependency " + targetId
                            + ": installed " + installed.get().getFriendlyString()
                            + ", requires " + dependency.getVersionRequirements();
                }
            } else if (dependency.getKind() == ModDependency.Kind.BREAKS) {
                Optional<Version> installed = installedVersionLookup.apply(targetId);
                if (installed.isPresent() && dependency.matches(installed.get())) {
                    return "Conflicts with installed mod " + targetId + " " + installed.get().getFriendlyString();
                }
            }
        }
        return null;
    }

    private static @NotNull Set<String> collectBundledModIds(
            @NotNull ZipFile zip,
            @NotNull LoaderModMetadata metadata,
            @NotNull String rootModId
    ) {
        Set<String> ids = new HashSet<>();
        ids.add(rootModId);

        for (NestedJarEntry nested : metadata.getJars()) {
            ZipEntry entry = zip.getEntry(nested.getFile());
            if (entry == null) {
                continue;
            }
            try (InputStream outer = zip.getInputStream(entry);
                 ZipInputStream nestedZip = new ZipInputStream(outer)) {
                ZipEntry inner;
                while ((inner = nestedZip.getNextEntry()) != null) {
                    if (FABRIC_MOD_JSON.equals(inner.getName())) {
                        collectNestedModIds(nestedZip, ids);
                        break;
                    }
                }
            } catch (IOException | RuntimeException ignored) {
                // Best-effort nested jar scan; strict checks still apply to external deps.
            }
        }
        return ids;
    }

    private static void collectNestedModIds(@NotNull InputStream stream, @NotNull Set<String> ids) {
        JsonElement parsed = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        if (!parsed.isJsonObject()) {
            return;
        }
        JsonObject obj = parsed.getAsJsonObject();
        if (obj.has("id") && obj.get("id").isJsonPrimitive() && obj.get("id").getAsJsonPrimitive().isString()) {
            String id = obj.get("id").getAsString();
            if (id != null && !id.isBlank()) {
                ids.add(id);
            }
        }
        if (obj.has("provides") && obj.get("provides").isJsonArray()) {
            for (JsonElement element : obj.getAsJsonArray("provides")) {
                if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
                    String provided = element.getAsString();
                    if (provided != null && !provided.isBlank()) {
                        ids.add(provided);
                    }
                }
            }
        }
    }

    private static @NotNull String computeDigestHex(
            @NotNull Path file,
            @NotNull UpdateRelease.Algorithm algorithm
    ) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm.jcaName());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Missing digest algorithm: " + algorithm.jcaName(), exception);
        }
        try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
            byte[] buffer = new byte[HASH_BUFFER_SIZE];
            while (in.read(buffer) != -1) {
                // Read stream to update digest.
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public sealed interface Result permits Result.Valid, Result.Invalid {
        record Valid(@NotNull ModMetadata metadata) implements Result {}

        record Invalid(@NotNull String reason) implements Result {}
    }
}
