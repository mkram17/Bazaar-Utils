package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.testsupport.utils.update.UpdateFixtures;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.metadata.ModOrigin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Update domain (VersionSupport, UpdateChannel, UpdateRelease)")
class UpdateDomainTest {
    @Nested
    @DisplayName("VersionSupport")
    class VersionSupportTests {
        @ParameterizedTest(name = "{0} < {1}")
        @CsvSource(delimiter = '|', value = {
                "1.0.0-alpha.1 | 1.0.0-beta.1",
                "1.0.0-beta.1  | 1.0.0-beta.2",
                "1.0.0-beta.2  | 1.0.0-beta.10",
                "1.0.0-beta.10 | 1.0.0-rc.1",
                "1.0.0-rc.1    | 1.0.0",
                "1.0.0         | 1.0.1",
                "1.0.1         | 1.1.0",
                "0.6.2-beta.5  | 1.0.0-alpha.1"
        })
        void ordersSemVerPrecedenceStrictly(String olderRaw, String newerRaw) {
            SemanticVersion older = VersionSupport.parseModVersion(olderRaw).orElseThrow();
            SemanticVersion newer = VersionSupport.parseModVersion(newerRaw).orElseThrow();

            assertTrue(VersionSupport.isNewer(newer, older));
            assertFalse(VersionSupport.isNewer(older, newer));
        }

        @Test
        void stripsLeadingVAndIgnoresBuildMetadataDuringComparison() {
            SemanticVersion withBuild = VersionSupport.parseModVersion("v1.0.0+mc26.2").orElseThrow();
            SemanticVersion plain = VersionSupport.parseModVersion("V1.0.0").orElseThrow();

            assertFalse(VersionSupport.isNewer(withBuild, plain));
            assertFalse(VersionSupport.isNewer(plain, withBuild));
            assertEquals("26.2", VersionSupport.extractMcVersionFromBuildKey(withBuild).orElseThrow().getFriendlyString());
        }

        @ParameterizedTest(name = "{0} -> {1} => significant={2}")
        @CsvSource(delimiter = '|', value = {
                "0.6.2-beta.5 | 1.0.0-alpha.1 | true",
                "1.0.0        | 1.1.0         | true",
                "1.0.0        | 2.0.0         | true",
                "1.0.0-beta.2 | 1.0.0         | true",
                "1.0.0        | 1.0.1         | false",
                "1.0.0-alpha  | 1.0.0-beta.1  | false",
                "2.0.0        | 1.5.0         | false",
                "1.0.0        | 1.0.0+mc26.2  | false"
        })
        void classifiesSignificantUpgradesWithoutFalsePositivesOnDowngrades(
                String previousRaw,
                String currentRaw,
                boolean expected
        ) {
            SemanticVersion previous = UpdateFixtures.semver(previousRaw);
            SemanticVersion current = UpdateFixtures.semver(currentRaw);

            assertEquals(expected, VersionSupport.isSignificantUpgrade(previous, current));
        }

        @ParameterizedTest(name = "mc={0} -> {1}")
        @CsvSource(delimiter = '|', value = {
                "26.2       | 26.2",
                "26.1.2     | 26.1.2",
                "1.21.11    | 1.21.11",
                "26.2-rc-1  | 26.2-rc.1"
        })
        void normalizesMinecraftVersionsViaFabricLookup(String raw, String expected) {
            Optional<SemanticVersion> parsed = VersionSupport.parseMinecraftVersion(raw);
            assertTrue(parsed.isPresent());
            assertEquals(expected, parsed.get().getFriendlyString());
        }

        @ParameterizedTest(name = "{0} => primary={1}, mc={2}")
        @CsvSource(delimiter = '|', value = {
                "bazaarutils-1.0.0-mc26.2.jar                | true  | 26.2",
                "bazaarutils-1.0.0-beta.1-mc26.3.jar         | true  | 26.3",
                "bazaarutils-0.6.2-beta.5.mc26.2.jar         | true  | 26.2",
                "bazaarutils-0.6.2-beta.4+mc1.21.11.jar      | true  | 1.21.11",
                "bazaarutils-1.0.0-mc26.2-sources.jar        | false | ''",
                "bazaarutils-1.0.0-mc26.2-javadoc.jar        | false | ''",
                "bazaarutils-1.0.0-mc26.2-dev.jar            | false | ''",
                "bazaarutils-1.0.0-mc26.2-plain.jar          | false | ''",
                "bazaarutils-1.0.0-mc26.2-api.jar            | false | ''",
                "bazaarutils-0.6.2-beta.4+mc1.21.11-sources.jar | false | ''",
                "README.md                                   | false | ''"
        })
        void classifiesPrimaryModJarsAndExtractsMinecraftVersion(
                String fileName,
                boolean expectedPrimary,
                String expectedMc
        ) {
            assertEquals(expectedPrimary, VersionSupport.isPrimaryModJar(fileName));
            Optional<SemanticVersion> extracted = VersionSupport.extractMcVersionFromAssetName(fileName);
            if (expectedMc.isEmpty()) {
                assertTrue(extracted.isEmpty());
            } else {
                assertEquals(expectedMc, extracted.orElseThrow().getFriendlyString());
            }
        }

        @Test
        void classifiesModOriginsDefensively(@TempDir Path tempDir) throws IOException {
            Path jar = tempDir.resolve("bazaarutils-1.0.0-mc26.2.jar");
            Files.writeString(jar, "jar");
            Path dir = tempDir.resolve("classes");
            Files.createDirectories(dir);

            ModOrigin jarOrigin = Mockito.mock(ModOrigin.class);
            Mockito.when(jarOrigin.getKind()).thenReturn(ModOrigin.Kind.PATH);
            Mockito.when(jarOrigin.getPaths()).thenReturn(List.of(jar));
            assertTrue(VersionSupport.Installation.fromOrigin("bazaarutils", UpdateFixtures.semver("1.0.0"), UpdateFixtures.semver("26.2"), jarOrigin).isInstallable());

            ModOrigin dirOrigin = Mockito.mock(ModOrigin.class);
            Mockito.when(dirOrigin.getKind()).thenReturn(ModOrigin.Kind.PATH);
            Mockito.when(dirOrigin.getPaths()).thenReturn(List.of(dir));
            assertFalse(VersionSupport.Installation.fromOrigin("bazaarutils", UpdateFixtures.semver("1.0.0"), UpdateFixtures.semver("26.2"), dirOrigin).isInstallable());

            ModOrigin nestedOrigin = Mockito.mock(ModOrigin.class);
            Mockito.when(nestedOrigin.getKind()).thenReturn(ModOrigin.Kind.NESTED);
            Mockito.when(nestedOrigin.getParentModId()).thenReturn("parentmod");
            VersionSupport.Installation nested = VersionSupport.Installation.fromOrigin("bazaarutils", UpdateFixtures.semver("1.0.0"), UpdateFixtures.semver("26.2"), nestedOrigin);
            assertFalse(nested.isInstallable());
            assertTrue(nested.nonInstallableReason().contains("parentmod"));

            VersionSupport.Installation missing = VersionSupport.Installation.fromOrigin("bazaarutils", UpdateFixtures.semver("1.0.0"), UpdateFixtures.semver("26.2"), null);
            assertEquals(ModOrigin.Kind.UNKNOWN, missing.originKind());
            assertFalse(missing.isInstallable());
        }
    }

    @Nested
    @DisplayName("UpdateChannel & localization")
    class UpdateChannelAndLangTests {
        @ParameterizedTest(name = "installed={0} -> auto effective={1}")
        @CsvSource(delimiter = '|', value = {
                "1.0.0         | STABLE",
                "1.0.0+mc26.2  | STABLE",
                "1.0.0-rc.1    | BETA",
                "1.0.0-beta.2  | BETA",
                "1.0.0-alpha.1 | ALPHA",
                "1.0.0-nightly | ALPHA"
        })
        void resolvesAutoChannelFromInstalledSemVer(String installedRaw, UpdateChannel expected) {
            assertEquals(expected, UpdateChannel.AUTO.resolveEffective(UpdateFixtures.semver(installedRaw)));
        }

        @Test
        void computesConservativeTiersAcrossPlatforms() {
            assertEquals(UpdateChannel.Tier.BETA, UpdateChannel.Tier.fromModrinthType("release", UpdateFixtures.semver("0.6.2-beta.5+mc26.2")));
            assertEquals(UpdateChannel.Tier.ALPHA, UpdateChannel.Tier.fromModrinthType("alpha", UpdateFixtures.semver("1.0.0")));
            assertEquals(UpdateChannel.Tier.BETA, UpdateChannel.Tier.fromGithubRelease(UpdateFixtures.semver("1.0.0"), true));
            assertEquals(UpdateChannel.Tier.STABLE, UpdateChannel.Tier.fromGithubRelease(UpdateFixtures.semver("1.0.0"), false));
            assertEquals(Set.of(UpdateChannel.Tier.STABLE), UpdateChannel.STABLE.allowedTiers(UpdateFixtures.semver("1.0.0-alpha.1")));
            assertEquals(Set.of(UpdateChannel.Tier.STABLE, UpdateChannel.Tier.RC, UpdateChannel.Tier.BETA), UpdateChannel.BETA.allowedTiers(UpdateFixtures.semver("1.0.0")));
        }

        @Test
        void enUsContainsAllUpdateChannelTranslationKeys() {
            LangAssertions.assertResolvesEnum(UpdateChannel.class);
            for (UpdateChannel channel : UpdateChannel.values()) {
                assertEquals(
                        "bazaarutils.update.channel." + channel.name().toLowerCase(java.util.Locale.ROOT) + ".label",
                        channel.getTranslationKey()
                );
            }
            LangAssertions.assertHasAllKeys(
                    "bazaarutils.config.general.update_channel.label",
                    "bazaarutils.config.general.update_channel.hint"
            );
        }
    }

    @Nested
    @DisplayName("UpdateRelease.selectBest")
    class UpdateReleaseSelectionTests {
        @Test
        void enforcesExactMinecraftVersionAndNoDiscontinuedNudge() {
            UpdateRelease otherMc = UpdateFixtures.release("2.0.0").mcVersions("26.3").build();
            UpdateRelease sameMc = UpdateFixtures.release("1.1.0").mcVersions("26.2").build();

            Optional<UpdateRelease> resolved = UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.0.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.STABLE,
                    List.of(otherMc, sameMc),
                    false
            );
            assertEquals(UpdateFixtures.semver("1.1.0"), resolved.orElseThrow().version());

            Optional<UpdateRelease> onlyOtherMc = UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.0.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.STABLE,
                    List.of(otherMc),
                    false
            );
            assertTrue(onlyOtherMc.isEmpty());
        }

        @Test
        void prefersHighestSemVerOverBackportAndFiltersChannels() {
            UpdateRelease backport = UpdateFixtures.release("1.0.1").mcVersions("26.2").build();
            UpdateRelease alpha = UpdateFixtures.release("2.0.0-alpha.1").mcVersions("26.2").build();
            UpdateRelease rc = UpdateFixtures.release("1.2.0-rc.1").mcVersions("26.2").build();

            // Installed 1.1.0 on STABLE must not downgrade to backport 1.0.1 or accept alpha/rc.
            assertTrue(UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.1.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.STABLE,
                    List.of(backport, alpha, rc),
                    false
            ).isEmpty());

            // BETA accepts rc (1.2.0-rc.1) but skips alpha (2.0.0-alpha.1).
            assertEquals(UpdateFixtures.semver("1.2.0-rc.1"), UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.1.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.BETA,
                    List.of(backport, alpha, rc),
                    false
            ).orElseThrow().version());

            // ALPHA picks 2.0.0-alpha.1.
            assertEquals(UpdateFixtures.semver("2.0.0-alpha.1"), UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.1.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.ALPHA,
                    List.of(backport, alpha, rc),
                    false
            ).orElseThrow().version());
        }

        @Test
        void forceOutdatedReturnsMatchingReleaseAndBreaksTiesTowardDownloadableArtifact() {
            UpdateRelease noArtifact = UpdateFixtures.release("1.0.0").mcVersions("26.2").noArtifact().build();
            UpdateRelease withArtifact = UpdateFixtures.release("1.0.0").mcVersions("26.2").build();

            Optional<UpdateRelease> resolved = UpdateRelease.selectBest(
                    UpdateFixtures.semver("1.0.0"),
                    UpdateFixtures.semver("26.2"),
                    UpdateChannel.STABLE,
                    List.of(noArtifact, withArtifact),
                    true
            );
            assertTrue(resolved.isPresent());
            assertTrue(resolved.get().artifact() != null);
        }
    }
}
