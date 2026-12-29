package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.commands.UpdateCommand;
import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.config.UpdateConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.MutableClock;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.update.UpdateFixtures;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.update.install.UpdateInstaller;
import com.github.mkram17.bazaarutils.utils.update.source.UpdateHttpClient;
import com.google.common.util.concurrent.MoreExecutors;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("UpdateManager & UpdateCommand")
class UpdateManagerAndCommandTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabric = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final PlayerChatFixture chat = PlayerChatFixture.extension();

    @Order(3)
    @RegisterExtension
    final UpdateConfigFixture config = UpdateConfigFixture.extension();

    @TempDir
    Path tempDir;

    private final MutableClock clock = MutableClock.utc("2026-12-26T12:00:00Z");

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Source failover, overrides & single-flight")
    class FailoverAndConcurrency {
        @Test
        void failsOverFromModrinthToGithubAndRespectsSourceOverride() {
            UpdateRelease githubRelease = UpdateFixtures.release("1.2.0")
                    .source(UpdateRelease.SourceId.GITHUB)
                    .mcVersions("26.2")
                    .build();
            UpdateReleaseSource failingModrinth = UpdateFixtures.failingSource(
                    UpdateRelease.SourceId.MODRINTH, new RuntimeException("HTTP 503"));
            UpdateReleaseSource github = UpdateFixtures.returningSource(
                    UpdateRelease.SourceId.GITHUB, List.of(githubRelease));

            UpdateManager manager = newManager(
                    List.of(failingModrinth, github),
                    UpdateFixtures.nonInstallable("1.0.0", "26.2", ModOrigin.Kind.PATH, "dev"),
                    noopInstaller()
            );

            UpdateManager.CheckOutcome outcome = manager.checkForUpdates(true, false).join();
            var available = assertInstanceOf(UpdateManager.CheckOutcome.Available.class, outcome);
            assertEquals(UpdateRelease.SourceId.GITHUB, available.release().source());
            assertInstanceOf(UpdateManager.State.Available.class, manager.state());

            // Pinning SOURCE_OVERRIDE to MODRINTH fails without falling back to GitHub.
            UpdateManager.Debug.SOURCE_OVERRIDE.set(UpdateRelease.SourceId.MODRINTH);
            UpdateManager.CheckOutcome pinned = manager.checkForUpdates(true, false).join();
            assertInstanceOf(UpdateManager.CheckOutcome.Failed.class, pinned);
        }

        @Test
        void sharesInFlightCheckFutureAcrossConcurrentCallers() throws InterruptedException {
            CompletableFuture<List<UpdateRelease>> gate = new CompletableFuture<>();
            CountDownLatch entered = new CountDownLatch(1);
            AtomicInteger calls = new AtomicInteger();
            UpdateReleaseSource slowSource = new UpdateReleaseSource() {
                @Override
                public @NotNull UpdateRelease.SourceId id() {
                    return UpdateRelease.SourceId.MODRINTH;
                }

                @Override
                public @NotNull CompletableFuture<List<UpdateRelease>> fetchReleases(@NotNull SemanticVersion mcVersion) {
                    calls.incrementAndGet();
                    entered.countDown();
                    return gate;
                }
            };

            UpdateManager manager = newManager(
                    List.of(slowSource),
                    UpdateFixtures.nonInstallable("1.0.0", "26.2", ModOrigin.Kind.PATH, "dev"),
                    noopInstaller()
            );

            CompletableFuture<UpdateManager.CheckOutcome> first = manager.checkForUpdates(false, false);
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            CompletableFuture<UpdateManager.CheckOutcome> second = manager.checkForUpdates(true, false);
            assertSame(first, second);

            gate.complete(List.of());
            assertInstanceOf(UpdateManager.CheckOutcome.UpToDate.class, first.join());
            assertEquals(1, calls.get());
        }
    }

    @Nested
    @DisplayName("Auto-install, non-installable fallback & verification")
    class InstallOutcomes {
        @Test
        void reportsNotInstallableWithoutDownloadingWhenOriginIsNestedOrUnpacked() {
            UpdateRelease candidate = UpdateFixtures.release("1.2.0").mcVersions("26.2").build();
            UpdateHttpClient http = Mockito.mock(UpdateHttpClient.class);
            UpdateManager manager = new UpdateManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of(candidate))),
                    () -> UpdateFixtures.nonInstallable("1.0.0", "26.2", ModOrigin.Kind.NESTED, "Nested inside parent"),
                    http,
                    noopInstaller(),
                    clock
            );

            try (MockedStatic<BazaarUtilsWorkerExecutor> executorMock = Mockito.mockStatic(
                    BazaarUtilsWorkerExecutor.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                executorMock.when(BazaarUtilsWorkerExecutor::io).thenReturn(MoreExecutors.newDirectExecutorService());

                BUConfig.AUTOMATIC_UPDATES_TOGGLE = true;
                UpdateManager.CheckOutcome check = manager.checkForUpdates(true, true).join();
                assertInstanceOf(UpdateManager.CheckOutcome.Available.class, check);
                Mockito.verifyNoInteractions(http);
                assertTrue(chat.infoMessages().stream().anyMatch(message -> message.text().contains("Nested inside parent")));
            }
        }

        @Test
        void stagesUpdateWhenDownloadAndVerificationSucceedAndReportsAlreadyStaged() {
            UpdateRelease candidate = UpdateFixtures.release("1.2.0").mcVersions("26.2").build();
            Path currentJar = tempDir.resolve("bazaarutils-1.0.0-mc26.2.jar");
            Path targetJar = tempDir.resolve("bazaarutils-1.2.0-mc26.2.jar");
            UpdateHttpClient http = Mockito.mock(UpdateHttpClient.class);
            Mockito.when(http.downloadToFile(Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenAnswer(inv -> CompletableFuture.completedFuture(
                            new UpdateHttpClient.DownloadedFile(inv.getArgument(1, Path.class), 100L, "abc")));

            UpdateInstaller installer = new UpdateInstaller() {
                @Override
                public @NotNull UpdateManager.InstallOutcome stage(
                        @NotNull UpdateRelease release,
                        @NotNull VersionSupport.Installation installation,
                        @NotNull Path downloadedJar,
                        @Nullable String computedDigestHex,
                        boolean forceOutdated,
                        boolean dryRun
                ) {
                    return new UpdateManager.InstallOutcome.Staged(release, currentJar, targetJar);
                }

                @Override
                public void cleanupStaleStaging() {}
            };

            UpdateManager manager = new UpdateManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of(candidate))),
                    () -> UpdateFixtures.installable("1.0.0", "26.2", currentJar),
                    http,
                    installer,
                    clock
            );

            manager.checkForUpdates(true, true).join();
            assertInstanceOf(UpdateManager.State.Staged.class, manager.state());

            UpdateManager.InstallOutcome second = manager.installAvailableUpdate().join();
            assertInstanceOf(UpdateManager.InstallOutcome.AlreadyStaged.class, second);
        }

        @Test
        void installAvailableUpdateFromIdleSkipsRedundantAvailableBanner() {
            UpdateRelease candidate = UpdateFixtures.release("1.2.0").mcVersions("26.2").build();
            Path currentJar = tempDir.resolve("bazaarutils-1.0.0-mc26.2.jar");
            Path targetJar = tempDir.resolve("bazaarutils-1.2.0-mc26.2.jar");
            UpdateHttpClient http = Mockito.mock(UpdateHttpClient.class);
            Mockito.when(http.downloadToFile(Mockito.any(), Mockito.any(), Mockito.any()))
                    .thenAnswer(inv -> CompletableFuture.completedFuture(
                            new UpdateHttpClient.DownloadedFile(inv.getArgument(1, Path.class), 100L, "abc")));

            UpdateInstaller installer = new UpdateInstaller() {
                @Override
                public @NotNull UpdateManager.InstallOutcome stage(
                        @NotNull UpdateRelease release,
                        @NotNull VersionSupport.Installation installation,
                        @NotNull Path downloadedJar,
                        @Nullable String computedDigestHex,
                        boolean forceOutdated,
                        boolean dryRun
                ) {
                    return new UpdateManager.InstallOutcome.Staged(release, currentJar, targetJar);
                }

                @Override
                public void cleanupStaleStaging() {}
            };

            UpdateManager manager = new UpdateManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of(candidate))),
                    () -> UpdateFixtures.installable("1.0.0", "26.2", currentJar),
                    http,
                    installer,
                    clock
            );

            try (MockedStatic<BazaarUtilsWorkerExecutor> executorMock = Mockito.mockStatic(
                    BazaarUtilsWorkerExecutor.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                executorMock.when(BazaarUtilsWorkerExecutor::io).thenReturn(MoreExecutors.newDirectExecutorService());

                UpdateManager.InstallOutcome outcome = manager.installAvailableUpdate().join();
                assertInstanceOf(UpdateManager.InstallOutcome.Staged.class, outcome);
                assertInstanceOf(UpdateManager.State.Staged.class, manager.state());
                assertTrue(chat.infoMessages().stream()
                        .noneMatch(message -> message.text().contains("Update available:") || message.text().contains("[Install]")));
                assertTrue(chat.infoMessages().stream()
                        .anyMatch(message -> message.text().contains("downloaded and verified")));
            }
        }

        @Test
        void onClientJoinDeliversQueuedBackgroundNoticeOnce() {
            UpdateRelease candidate = UpdateFixtures.release("1.2.0").mcVersions("26.2").build();
            UpdateManager manager = newManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of(candidate))),
                    UpdateFixtures.nonInstallable("1.0.0", "26.2", ModOrigin.Kind.PATH, "dev"),
                    noopInstaller()
            );

            try (MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(
                    Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
                 MockedStatic<TickScheduler> tickMock = Mockito.mockStatic(
                    TickScheduler.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                minecraftMock.when(Minecraft::getInstance).thenReturn(null);

                UpdateManager.CheckOutcome outcome = manager.checkForUpdates(false, false).join();
                assertInstanceOf(UpdateManager.CheckOutcome.Available.class, outcome);
                chat.assertNoInfo();

                Minecraft client = Mockito.mock(Minecraft.class);
                manager.onClientJoin(client);
                manager.onClientJoin(client);

                ArgumentCaptor<Runnable> taskCaptor = ArgumentCaptor.forClass(Runnable.class);
                tickMock.verify(() -> TickScheduler.schedule(Mockito.eq(60), taskCaptor.capture()), Mockito.times(1));

                taskCaptor.getValue().run();
                assertEquals(1, chat.infoMessages().size());
                assertTrue(chat.infoMessages().getFirst().text().contains("Update available: 1.2.0"));
            }
        }
    }

    @Nested
    @DisplayName("Debug dump & /bu update command")
    class DiagnosticsAndCommand {
        @Test
        void buildsDebugDumpAndRoutesUpdateCommandSubcommands() throws CommandSyntaxException {
            UpdateManager manager = newManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of())),
                    UpdateFixtures.nonInstallable("1.0.0-alpha", "26.2", ModOrigin.Kind.PATH, "Running from unpacked/non-JAR path"),
                    noopInstaller()
            );

            DebugDumpEntry dump = UpdateManager.debugDump(manager);
            String body = new DebugDumps(List.of(dump)).build(dump).toPlainBody();
            assertTrue(body.contains("Installation: 1.0.0-alpha (MC 26.2, origin=PATH, installable=false)"), body);
            assertTrue(body.contains("Channel: effective=ALPHA (configured=AUTO, override=none)"), body);
            assertTrue(body.contains("Sources: Modrinth"), body);
            assertFalse(body.contains("[Modrinth]"), body);
            assertFalse(body.contains("Mod Version:"), body);
            assertFalse(body.contains("Minecraft Version:"), body);

            CommandDispatcher<FabricClientCommandSource> dispatcher = new CommandDispatcher<>();
            UpdateCommand command = new UpdateCommand(manager);
            dispatcher.register(command.getCommandBuilder(ClientCommands.literal(command.getCommandName())));
            FabricClientCommandSource source = Mockito.mock(FabricClientCommandSource.class);

            assertEquals(1, dispatcher.execute("update status", source));
            assertTrue(chat.infoMessages().stream().anyMatch(message -> message.text().contains("Installed: 1.0.0-alpha")));

            chat.clear();
            assertEquals(1, dispatcher.execute("update check", source));
            assertTrue(chat.infoMessages().stream().anyMatch(message -> message.text().contains("Checking for Bazaar Utils updates")));
        }

        @Test
        void unexpectedUpdateCheckFailureAttachesUpdatesDumpTopic() {
            UpdateManager manager = newManager(
                    List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of())),
                    UpdateFixtures.nonInstallable("1.0.0", "26.2", ModOrigin.Kind.PATH, "dev"),
                    noopInstaller()
            );

            try (MockedStatic<BazaarUtilsWorkerExecutor> executorMock = Mockito.mockStatic(BazaarUtilsWorkerExecutor.class)) {
                executorMock.when(BazaarUtilsWorkerExecutor::io).thenReturn(MoreExecutors.newDirectExecutorService());
                UpdateManager throwingManager = new UpdateManager(
                        List.of(UpdateFixtures.returningSource(UpdateRelease.SourceId.MODRINTH, List.of())),
                        () -> {
                            throw new IllegalStateException("install probe boom");
                        },
                        Mockito.mock(UpdateHttpClient.class),
                        noopInstaller(),
                        clock
                );

                UpdateManager.CheckOutcome outcome = throwingManager.checkForUpdates(true, false).join();
                assertInstanceOf(UpdateManager.CheckOutcome.Failed.class, outcome);

                var err = chat.assertError(PlayerChatFixture.ErrorKind.SILENT, ErrorSource.of("update/manager/check"));
                assertNotNull(err.report());
                String rendered = err.report().render(err.sourceKey(), err.message(), err.cause(),
                        topicId -> topicId.equals(UpdateManager.TOPIC.id())
                                ? Optional.of(new DebugDumps(List.of(UpdateManager.debugDump(manager)))
                                        .build(UpdateManager.debugDump(manager)))
                                : Optional.empty());
                assertTrue(rendered.contains("Bazaar Utils - Updates") || rendered.contains("Installation:"), rendered);
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private @NotNull UpdateManager newManager(
            @NotNull List<UpdateReleaseSource> sources,
            @NotNull VersionSupport.Installation installation,
            @NotNull UpdateInstaller installer
    ) {
        return new UpdateManager(sources, () -> installation, Mockito.mock(UpdateHttpClient.class), installer, clock);
    }

    private static @NotNull UpdateInstaller noopInstaller() {
        return new UpdateInstaller() {
            @Override
            public @NotNull UpdateManager.InstallOutcome stage(
                    @NotNull UpdateRelease release,
                    @NotNull VersionSupport.Installation installation,
                    @NotNull Path downloadedJar,
                    @Nullable String computedDigestHex,
                    boolean forceOutdated,
                    boolean dryRun
            ) {
                return new UpdateManager.InstallOutcome.DryRunVerified(release, release.version().getFriendlyString());
            }

            @Override
            public void cleanupStaleStaging() {}
        };
    }
}
