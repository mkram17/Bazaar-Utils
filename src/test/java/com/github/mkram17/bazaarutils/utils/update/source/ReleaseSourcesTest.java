package com.github.mkram17.bazaarutils.utils.update.source;

import com.github.mkram17.bazaarutils.utils.update.UpdateChannel;
import com.github.mkram17.bazaarutils.utils.update.UpdateRelease;

import net.fabricmc.loader.api.SemanticVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("Release source JSON parsing (Modrinth & GitHub)")
class ReleaseSourcesTest {
    @Nested
    @DisplayName("ModrinthReleaseSource")
    class ModrinthParsing {
        @Test
        void parsesPrimaryJarSha512PageUrlAndConservativeBetaTier() {
            String json = """
                    [
                      {
                        "id": "abc123",
                        "name": "Bazaar Utils 0.6.2-beta.5 for 26.2",
                        "version_number": "0.6.2-beta.5+mc26.2",
                        "version_type": "release",
                        "game_versions": ["26.2"],
                        "files": [
                          {
                            "filename": "bazaarutils-0.6.2-beta.5+mc26.2-sources.jar",
                            "url": "https://cdn.modrinth.com/data/c4u7nzUZ/versions/abc123/sources.jar",
                            "primary": false,
                            "size": 100,
                            "hashes": { "sha512": "deadbeef" }
                          },
                          {
                            "filename": "bazaarutils-0.6.2-beta.5+mc26.2.jar",
                            "url": "https://cdn.modrinth.com/data/c4u7nzUZ/versions/abc123/mod.jar",
                            "primary": true,
                            "size": 2984791,
                            "hashes": { "sha512": "0123abcd" }
                          }
                        ]
                      }
                    ]
                    """;

            List<UpdateRelease> parsed = ModrinthReleaseSource.parseReleases(json);
            assertEquals(1, parsed.size());

            UpdateRelease release = parsed.getFirst();
            assertEquals(UpdateRelease.SourceId.MODRINTH, release.source());
            assertEquals("0.6.2-beta.5+mc26.2", release.version().getFriendlyString());
            assertEquals(UpdateChannel.Tier.BETA, release.tier());
            assertEquals("https://modrinth.com/mod/bazaar-utils/version/abc123", release.pageUrl().toString());
            assertNotNull(release.artifact());
            assertEquals("bazaarutils-0.6.2-beta.5+mc26.2.jar", release.artifact().fileName());
            assertEquals(UpdateRelease.Algorithm.SHA_512, release.artifact().expectedDigest().algorithm());
            assertEquals("0123abcd", release.artifact().expectedDigest().hex());
            assertEquals(2984791L, release.artifact().sizeBytes());
        }

        @Test
        void requestsFabricAndExactMinecraftVersionWithoutChangelog() throws Exception {
            UpdateHttpClient http = Mockito.mock(UpdateHttpClient.class);
            Mockito.when(http.getJson(Mockito.any(), Mockito.any()))
                    .thenReturn(CompletableFuture.completedFuture("[]"));

            ModrinthReleaseSource source = new ModrinthReleaseSource(http);
            assertTrue(source.fetchReleases(SemanticVersion.parse("26.2")).join().isEmpty());

            ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, String>> headersCaptor = ArgumentCaptor.forClass(Map.class);
            Mockito.verify(http).getJson(uriCaptor.capture(), headersCaptor.capture());

            String uri = uriCaptor.getValue().toString();
            assertTrue(uri.startsWith("https://api.modrinth.com/v2/project/c4u7nzUZ/version?"), uri);
            assertTrue(uri.contains("loaders=%5B%22fabric%22%5D"), uri);
            assertTrue(uri.contains("game_versions=%5B%2226.2%22%5D"), uri);
            assertTrue(uri.contains("include_changelog=false"), uri);
            assertEquals("application/json", headersCaptor.getValue().get("Accept"));
        }
    }

    @Nested
    @DisplayName("GithubReleaseSource")
    class GithubParsing {
        @Test
        void parsesUnifiedMultiMcReleaseAndSkipsDraftAndSourcesAssets() {
            String json = """
                    [
                      {
                        "tag_name": "v1.0.0-draft",
                        "draft": true,
                        "prerelease": false,
                        "html_url": "https://github.com/mkram17/Bazaar-Utils/releases/tag/v1.0.0-draft",
                        "assets": [
                          {
                            "name": "bazaarutils-1.0.0-mc26.2.jar",
                            "browser_download_url": "https://example.invalid/draft.jar"
                          }
                        ]
                      },
                      {
                        "tag_name": "v1.0.0",
                        "name": "Bazaar Utils v1.0.0",
                        "draft": false,
                        "prerelease": false,
                        "html_url": "https://github.com/mkram17/Bazaar-Utils/releases/tag/v1.0.0",
                        "assets": [
                          {
                            "name": "bazaarutils-1.0.0-mc26.2-sources.jar",
                            "browser_download_url": "https://example.invalid/sources.jar",
                            "size": 100
                          },
                          {
                            "name": "bazaarutils-1.0.0-mc26.2.jar",
                            "browser_download_url": "https://github.com/mkram17/Bazaar-Utils/releases/download/v1.0.0/bazaarutils-1.0.0-mc26.2.jar",
                            "digest": "sha256:aabbccdd",
                            "size": 3000000
                          },
                          {
                            "name": "bazaarutils-1.0.0-mc26.3.jar",
                            "browser_download_url": "https://github.com/mkram17/Bazaar-Utils/releases/download/v1.0.0/bazaarutils-1.0.0-mc26.3.jar",
                            "digest": "sha256:11223344",
                            "size": 3000001
                          }
                        ]
                      }
                    ]
                    """;

            List<UpdateRelease> parsed = GithubReleaseSource.parseReleases(json);
            assertEquals(2, parsed.size());

            assertEquals("26.2", parsed.get(0).supportedMcVersions().iterator().next().getFriendlyString());
            assertEquals("bazaarutils-1.0.0-mc26.2.jar", parsed.get(0).artifact().fileName());
            assertEquals(UpdateRelease.Algorithm.SHA_256, parsed.get(0).artifact().expectedDigest().algorithm());
            assertEquals("aabbccdd", parsed.get(0).artifact().expectedDigest().hex());
            assertEquals(UpdateChannel.Tier.STABLE, parsed.get(0).tier());

            assertEquals("26.3", parsed.get(1).supportedMcVersions().iterator().next().getFriendlyString());
            assertEquals("11223344", parsed.get(1).artifact().expectedDigest().hex());
        }

        @Test
        void parsesLegacyPerMcTagAndDotMangledAssetAndGuardsPrereleaseFlag() {
            String json = """
                    [
                      {
                        "tag_name": "v0.6.2-beta.5+mc26.2",
                        "draft": false,
                        "prerelease": false,
                        "html_url": "https://github.com/mkram17/Bazaar-Utils/releases/tag/v0.6.2-beta.5%2Bmc26.2",
                        "assets": [
                          {
                            "name": "bazaarutils-0.6.2-beta.5.mc26.2.jar",
                            "browser_download_url": "https://github.com/mkram17/Bazaar-Utils/releases/download/v0.6.2-beta.5%2Bmc26.2/bazaarutils-0.6.2-beta.5.mc26.2.jar",
                            "digest": "sha256:7197b2ae"
                          }
                        ]
                      },
                      {
                        "tag_name": "v1.1.0",
                        "draft": false,
                        "prerelease": true,
                        "html_url": "https://github.com/mkram17/Bazaar-Utils/releases/tag/v1.1.0",
                        "assets": [
                          {
                            "name": "bazaarutils-1.1.0-mc26.2.jar",
                            "browser_download_url": "https://example.invalid/pre.jar"
                          }
                        ]
                      }
                    ]
                    """;

            List<UpdateRelease> parsed = GithubReleaseSource.parseReleases(json);
            assertEquals(2, parsed.size());

            assertEquals(UpdateChannel.Tier.BETA, parsed.get(0).tier());
            assertEquals("26.2", parsed.get(0).supportedMcVersions().iterator().next().getFriendlyString());
            assertEquals("7197b2ae", parsed.get(0).artifact().expectedDigest().hex());

            assertEquals(UpdateChannel.Tier.BETA, parsed.get(1).tier());
            assertTrue(parsed.get(1).artifact().expectedDigest() == null);
        }

        @Test
        void passesGithubApiHeadersWhenFetchingReleases() throws Exception {
            UpdateHttpClient http = Mockito.mock(UpdateHttpClient.class);
            Mockito.when(http.getJson(Mockito.any(), Mockito.any()))
                    .thenReturn(CompletableFuture.completedFuture("[]"));

            GithubReleaseSource source = new GithubReleaseSource(http);
            assertTrue(source.fetchReleases(SemanticVersion.parse("26.2")).join().isEmpty());

            ArgumentCaptor<URI> uriCaptor = ArgumentCaptor.forClass(URI.class);
            @SuppressWarnings("unchecked")
            ArgumentCaptor<Map<String, String>> headersCaptor = ArgumentCaptor.forClass(Map.class);
            Mockito.verify(http).getJson(uriCaptor.capture(), headersCaptor.capture());

            assertEquals(
                    "https://api.github.com/repos/mkram17/Bazaar-Utils/releases?per_page=50",
                    uriCaptor.getValue().toString()
            );
            assertEquals("application/vnd.github+json", headersCaptor.getValue().get("Accept"));
            assertEquals("2022-11-28", headersCaptor.getValue().get("X-GitHub-Api-Version"));
        }
    }
}
