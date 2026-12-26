package com.github.mkram17.bazaarutils.testsupport.utils.update;

import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;
import com.github.mkram17.bazaarutils.utils.update.UpdateManager;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;
import com.github.mkram17.bazaarutils.utils.update.UpdateReleaseSource;
import com.github.mkram17.bazaarutils.utils.update.VersionSupport;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Shared builders, synthetic JAR generators, and API payload fixtures for {@code utils/update/} tests.
 */
public final class UpdateFixtures {
    private UpdateFixtures() {}

    // ── Version & Release Builders ────────────────────────────────────────

    public static @NotNull SemanticVersion semver(@NotNull String raw) {
        try {
            return SemanticVersion.parse(VersionSupport.stripLeadingV(raw));
        } catch (VersionParsingException exception) {
            throw new AssertionError("Invalid test SemVer: " + raw, exception);
        }
    }

    public static @NotNull ReleaseBuilder release(@NotNull String version) {
        return new ReleaseBuilder(semver(version));
    }

    public static @NotNull VersionSupport.Installation installable(
            @NotNull String modVersion,
            @NotNull String mcVersion,
            @NotNull Path jarPath
    ) {
        return new VersionSupport.Installation(
                "bazaarutils",
                semver(modVersion),
                semver(mcVersion),
                ModOrigin.Kind.PATH,
                jarPath,
                null
        );
    }

    public static @NotNull VersionSupport.Installation nonInstallable(
            @NotNull String modVersion,
            @NotNull String mcVersion,
            @NotNull ModOrigin.Kind kind,
            @NotNull String reason
    ) {
        return new VersionSupport.Installation(
                "bazaarutils",
                semver(modVersion),
                semver(mcVersion),
                kind,
                null,
                reason
        );
    }

    // ── Synthetic JARs & Hashing ──────────────────────────────────────────

    public static @NotNull Path writeModJar(
            @NotNull Path jarPath,
            @NotNull String modId,
            @NotNull String version,
            @NotNull Map<String, String> depends,
            @NotNull Map<String, String> breaks,
            @NotNull Map<String, String> nestedMods
    ) throws IOException {
        Files.createDirectories(jarPath.getParent());
        List<String> jarPaths = new ArrayList<>();
        Map<String, byte[]> nestedBytes = new LinkedHashMap<>();

        for (Map.Entry<String, String> nested : nestedMods.entrySet()) {
            String nestedPath = "META-INF/jars/" + nested.getKey() + "-" + nested.getValue() + ".jar";
            jarPaths.add(nestedPath);
            nestedBytes.put(nestedPath, buildNestedModJarBytes(nested.getKey(), nested.getValue()));
        }

        String manifestJson = buildFabricModJson(modId, version, depends, breaks, jarPaths);
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            for (Map.Entry<String, byte[]> entry : nestedBytes.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jarPath;
    }

    public static @NotNull Path writeEmptyJar(@NotNull Path jarPath) throws IOException {
        Files.createDirectories(jarPath.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jarPath))) {
            zip.putNextEntry(new ZipEntry("README.txt"));
            zip.write("sources only".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jarPath;
    }

    public static @NotNull String digestHex(
            @NotNull Path file,
            @NotNull UpdateRelease.Algorithm algorithm
    ) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm.jcaName());
            try (InputStream in = Files.newInputStream(file)) {
                byte[] buffer = new byte[4096];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
    }

    // ── Fake Sources ──────────────────────────────────────────────────────

    public static @NotNull UpdateReleaseSource returningSource(
            @NotNull UpdateRelease.SourceId id,
            @NotNull List<UpdateRelease> releases
    ) {
        return new UpdateReleaseSource() {
            @Override
            public @NotNull UpdateRelease.SourceId id() {
                return id;
            }

            @Override
            public @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion mcVersion) {
                return CompletableFuture.completedFuture(releases);
            }
        };
    }

    public static @NotNull UpdateReleaseSource failingSource(
            @NotNull UpdateRelease.SourceId id,
            @NotNull Throwable error
    ) {
        return new UpdateReleaseSource() {
            @Override
            public @NotNull UpdateRelease.SourceId id() {
                return id;
            }

            @Override
            public @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion mcVersion) {
                return CompletableFuture.failedFuture(error);
            }
        };
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static byte[] buildNestedModJarBytes(@NotNull String modId, @NotNull String version) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            String json = buildFabricModJson(modId, version, Map.of(), Map.of(), List.of());
            zip.write(json.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return buffer.toByteArray();
    }

    private static @NotNull String buildFabricModJson(
            @NotNull String modId,
            @NotNull String version,
            @NotNull Map<String, String> depends,
            @NotNull Map<String, String> breaks,
            @NotNull List<String> jars
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"schemaVersion\": 1,\n");
        sb.append("  \"id\": \"").append(modId).append("\",\n");
        sb.append("  \"version\": \"").append(version).append("\",\n");
        sb.append("  \"name\": \"").append(modId).append("\",\n");
        sb.append("  \"environment\": \"client\"");
        if (!depends.isEmpty()) {
            sb.append(",\n  \"depends\": ").append(jsonObject(depends));
        }
        if (!breaks.isEmpty()) {
            sb.append(",\n  \"breaks\": ").append(jsonObject(breaks));
        }
        if (!jars.isEmpty()) {
            sb.append(",\n  \"jars\": [");
            for (int i = 0; i < jars.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append("{\"file\": \"").append(jars.get(i)).append("\"}");
            }
            sb.append("]");
        }
        sb.append("\n}");
        return sb.toString();
    }

    private static @NotNull String jsonObject(@NotNull Map<String, String> entries) {
        StringBuilder sb = new StringBuilder("{");
        int i = 0;
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            if (i++ > 0) sb.append(", ");
            sb.append("\"").append(entry.getKey()).append("\": \"").append(entry.getValue()).append("\"");
        }
        return sb.append("}").toString();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public static final class ReleaseBuilder {
        private final SemanticVersion version;

        private UpdateRelease.SourceId source = UpdateRelease.SourceId.MODRINTH;
        private String displayName;
        private UpdateChannel.Tier tier;
        private Set<SemanticVersion> mcVersions = Set.of(semver("26.2"));
        private URI pageUrl = URI.create("https://modrinth.com/mod/bazaar-utils/version/test");
        private @Nullable UpdateRelease.Artifact artifact;

        private ReleaseBuilder(@NotNull SemanticVersion version) {
            this.version = version;
            this.displayName = "Bazaar Utils " + version.getFriendlyString();
            this.tier = UpdateChannel.Tier.fromSemanticVersion(version);
            this.artifact = new UpdateRelease.Artifact(
                    "bazaarutils-" + version.getFriendlyString().split("\\+")[0] + "-mc26.2.jar",
                    URI.create("https://cdn.modrinth.com/data/test/bazaarutils.jar"),
                    null,
                    1234L
            );
        }

        public @NotNull ReleaseBuilder source(@NotNull UpdateRelease.SourceId source) {
            this.source = source;
            return this;
        }

        public @NotNull ReleaseBuilder displayName(@NotNull String displayName) {
            this.displayName = displayName;
            return this;
        }

        public @NotNull ReleaseBuilder tier(@NotNull UpdateChannel.Tier tier) {
            this.tier = tier;
            return this;
        }

        public @NotNull ReleaseBuilder mcVersions(@NotNull String... mcVersions) {
            this.mcVersions = java.util.Arrays.stream(mcVersions)
                    .map(UpdateFixtures::semver)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
            return this;
        }

        public @NotNull ReleaseBuilder pageUrl(@NotNull String uri) {
            this.pageUrl = URI.create(uri);
            return this;
        }

        public @NotNull ReleaseBuilder artifact(@Nullable UpdateRelease.Artifact artifact) {
            this.artifact = artifact;
            return this;
        }

        public @NotNull ReleaseBuilder noArtifact() {
            this.artifact = null;
            return this;
        }

        public @NotNull UpdateRelease build() {
            return new UpdateRelease(source, version, displayName, tier, mcVersions, pageUrl, artifact);
        }
    }
}
