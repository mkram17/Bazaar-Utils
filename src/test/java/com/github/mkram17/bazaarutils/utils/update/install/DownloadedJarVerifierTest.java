package com.github.mkram17.bazaarutils.utils.update.install;

import com.github.mkram17.bazaarutils.testsupport.utils.update.UpdateFixtures;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;

import net.fabricmc.loader.api.Version;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("DownloadedJarVerifier (digest + Fabric ModMetadataParser & ModDependency)")
class DownloadedJarVerifierTest {
    @TempDir
    Path tempDir;

    // ── Tests ─────────────────────────────────────────────────────────────

    @Test
    void acceptsValidJarMatchingDigestVersionDependenciesAndBundledNestedJar() throws IOException {
        Path jar = UpdateFixtures.writeModJar(
                tempDir.resolve("bazaarutils-1.1.0-mc26.2.jar"),
                "bazaarutils",
                "1.1.0+mc26.2",
                Map.of("minecraft", ">=26.2 <=26.2", "fabricloader", ">=0.19.3", "skyblock-api", "*"),
                Map.of("badmod", "*"),
                Map.of("skyblock-api", "4.3.3")
        );
        String sha256 = UpdateFixtures.digestHex(jar, UpdateRelease.Algorithm.SHA_256);
        UpdateRelease release = releaseWithDigest("1.1.0", UpdateRelease.Algorithm.SHA_256, sha256);

        DownloadedJarVerifier verifier = new DownloadedJarVerifier(
                modId -> switch (modId) {
                    case "minecraft" -> Optional.of(UpdateFixtures.semver("26.2"));
                    case "fabricloader" -> Optional.of(UpdateFixtures.semver("0.19.5"));
                    default -> Optional.empty();
                },
                tempDir.resolve("config"),
                false
        );

        DownloadedJarVerifier.Result result = verifier.verify(
                jar,
                release,
                UpdateFixtures.installable("1.0.0", "26.2", tempDir.resolve("old.jar")),
                sha256,
                false
        );
        DownloadedJarVerifier.Result.Valid valid = assertInstanceOf(DownloadedJarVerifier.Result.Valid.class, result);
        assertEquals("bazaarutils", valid.metadata().getId());
    }

    @Test
    void rejectsChecksumMismatchMissingManifestWrongModIdAndVersionMismatch() throws IOException {
        Path validJar = UpdateFixtures.writeModJar(
                tempDir.resolve("valid.jar"), "bazaarutils", "1.1.0", Map.of(), Map.of(), Map.of()
        );
        Path sourcesJar = UpdateFixtures.writeEmptyJar(tempDir.resolve("sources.jar"));
        Path wrongIdJar = UpdateFixtures.writeModJar(
                tempDir.resolve("wrong.jar"), "othermod", "1.1.0", Map.of(), Map.of(), Map.of()
        );
        DownloadedJarVerifier verifier = new DownloadedJarVerifier(id -> Optional.empty(), tempDir.resolve("config"), false);
        var installed = UpdateFixtures.installable("1.0.0", "26.2", tempDir.resolve("old.jar"));

        var badHash = verifier.verify(
                validJar,
                releaseWithDigest("1.1.0", UpdateRelease.Algorithm.SHA_512, "deadbeef"),
                installed,
                "cafebabe",
                false
        );
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, badHash).reason().contains("Checksum"));

        var missingManifest = verifier.verify(sourcesJar, UpdateFixtures.release("1.1.0").build(), installed, null, false);
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, missingManifest).reason().contains("fabric.mod.json"));

        var wrongId = verifier.verify(wrongIdJar, UpdateFixtures.release("1.1.0").build(), installed, null, false);
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, wrongId).reason().contains("othermod"));

        var versionMismatch = verifier.verify(validJar, UpdateFixtures.release("1.2.0").build(), installed, null, false);
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, versionMismatch).reason().contains("does not match"));

        var notNewer = verifier.verify(
                validJar,
                UpdateFixtures.release("1.1.0").build(),
                UpdateFixtures.installable("1.1.0", "26.2", tempDir.resolve("old.jar")),
                null,
                false
        );
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, notNewer).reason().contains("not newer"));
    }

    @Test
    void rejectsUnmetDependsAndMatchingBreaks() throws IOException {
        Path jar = UpdateFixtures.writeModJar(
                tempDir.resolve("dep-check.jar"),
                "bazaarutils",
                "1.1.0",
                Map.of("fabricloader", ">=0.20.0", "java", ">=25"),
                Map.of("conflictmod", ">=1.0.0"),
                Map.of()
        );
        var release = UpdateFixtures.release("1.1.0").build();
        var installed = UpdateFixtures.installable("1.0.0", "26.2", tempDir.resolve("old.jar"));

        DownloadedJarVerifier oldLoader = new DownloadedJarVerifier(
                modId -> switch (modId) {
                    case "fabricloader" -> Optional.of(UpdateFixtures.semver("0.19.5"));
                    case "java" -> Optional.of(UpdateFixtures.semver("25"));
                    default -> Optional.empty();
                },
                tempDir.resolve("config"),
                false
        );
        var loaderFail = oldLoader.verify(jar, release, installed, null, false);
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, loaderFail).reason().contains("fabricloader"));

        DownloadedJarVerifier conflictInstalled = new DownloadedJarVerifier(
                modId -> switch (modId) {
                    case "fabricloader" -> Optional.of(UpdateFixtures.semver("0.20.1"));
                    case "java" -> Optional.of(UpdateFixtures.semver("25"));
                    case "conflictmod" -> Optional.of((Version) UpdateFixtures.semver("1.2.0"));
                    default -> Optional.empty();
                },
                tempDir.resolve("config"),
                false
        );
        var breaksFail = conflictInstalled.verify(jar, release, installed, null, false);
        assertTrue(assertInstanceOf(DownloadedJarVerifier.Result.Invalid.class, breaksFail).reason().contains("conflictmod"));
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static UpdateRelease releaseWithDigest(
            String version,
            UpdateRelease.Algorithm algorithm,
            String hex
    ) {
        return UpdateFixtures.release(version)
                .artifact(new UpdateRelease.Artifact(
                        "bazaarutils-" + version + "-mc26.2.jar",
                        URI.create("https://example.invalid/mod.jar"),
                        new UpdateRelease.Digest(algorithm, hex),
                        100L
                ))
                .build();
    }
}
