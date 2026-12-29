package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.config.BUConfig;
import com.github.mkram17.bazaarutils.config.hidden.MetadataConfig;
import com.github.mkram17.bazaarutils.config.util.ConfigUtil;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientJoin;
import com.github.mkram17.bazaarutils.core.lifecycle.OnClientStarted;
import com.github.mkram17.bazaarutils.core.lifecycle.OnModuleInit;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.TickScheduler;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.github.mkram17.bazaarutils.utils.update.install.UpdateInstaller;
import com.github.mkram17.bazaarutils.utils.update.source.UpdateHttpClient;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.metadata.CustomValue;
import net.fabricmc.loader.api.metadata.ModMetadata;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Coordinates update discovery, failover across {@link UpdateReleaseSource} providers, verified
 * pre-exit staging via {@link UpdateInstaller}, session-safe chat delivery, and diagnostics.
 */
@BazaarUtilsModule
public final class UpdateManager implements OnModuleInit, OnClientStarted, OnClientJoin {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(UpdateManager.class);
    private static final int JOIN_NOTICE_DELAY_TICKS = 60;

    private final @NotNull List<UpdateReleaseSource> sources;
    private final @NotNull Supplier<VersionSupport.Installation> installationSupplier;
    private final @NotNull UpdateHttpClient httpClient;
    private final @NotNull UpdateInstaller installer;
    private final @NotNull Clock clock;

    private final AtomicReference<CompletableFuture<CheckOutcome>> inFlightCheck = new AtomicReference<>();
    private final AtomicReference<CompletableFuture<InstallOutcome>> inFlightInstall = new AtomicReference<>();
    private final AtomicReference<State> state = new AtomicReference<>(new State.Idle());
    private final AtomicReference<Component> pendingSessionNotice = new AtomicReference<>();
    private final AtomicBoolean sessionNoticeDelivered = new AtomicBoolean(false);

    public UpdateManager(@NotNull List<UpdateReleaseSource> sources, @NotNull UpdateHttpClient httpClient) {
        this(
                sources,
                VersionSupport.Installation::current,
                httpClient,
                new UpdateInstaller.LibAutoUpdate(),
                Clock.systemUTC()
        );
    }

    UpdateManager(
            @NotNull List<UpdateReleaseSource> sources,
            @NotNull Supplier<VersionSupport.Installation> installationSupplier,
            @NotNull UpdateHttpClient httpClient,
            @NotNull UpdateInstaller installer,
            @NotNull Clock clock
    ) {
        this.sources = List.copyOf(sources);
        this.installationSupplier = installationSupplier;
        this.httpClient = httpClient;
        this.installer = installer;
        this.clock = clock;
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @Override
    public void onModuleInit() {
        updateModProperties();
        CompletableFuture.runAsync(installer::cleanupStaleStaging, BazaarUtilsWorkerExecutor.io());
    }

    @Override
    public void onClientStarted(@NotNull Minecraft client) {
        if (DeveloperTools.IS_DEV && !Debug.ALLOW_IN_DEV.get()) {
            LOG.debug("Skipping automatic startup update check in development environment.");
            state.set(new State.Idle());
            return;
        }
        checkForUpdates(false, BUConfig.AUTOMATIC_UPDATES_TOGGLE);
    }

    @Override
    public void onClientJoin(@NotNull Minecraft client) {
        Component notice = pendingSessionNotice.get();
        if (notice == null || !sessionNoticeDelivered.compareAndSet(false, true)) {
            return;
        }
        TickScheduler.schedule(JOIN_NOTICE_DELAY_TICKS, () -> PlayerChat.info(notice));
    }

    // ── Public API ────────────────────────────────────────────────────────

    public @NotNull State state() {
        return state.get();
    }

    public @NotNull VersionSupport.Installation installation() {
        return installationSupplier.get();
    }

    public @NotNull List<UpdateReleaseSource> sources() {
        return sources;
    }

    public @NotNull UpdateChannel configuredChannel() {
        UpdateChannel override = Debug.CHANNEL_OVERRIDE.get();
        return override != null ? override : Objects.requireNonNullElse(BUConfig.UPDATE_CHANNEL, UpdateChannel.AUTO);
    }

    public @NotNull UpdateChannel effectiveChannel() {
        return configuredChannel().resolveEffective(installation().modVersion());
    }

    /** Updates persisted {@link MetadataConfig} version metadata and significant-upgrade flag. */
    public void updateModProperties() {
        ModMetadata metadata = FabricEnvironment.self().metadata().orElseThrow();

        CustomValue updateNotesValue = metadata.getCustomValue("latestMinorUpdateNotes");
        if (updateNotesValue != null) {
            MetadataConfig.UPDATE_NOTES = updateNotesValue.getAsString();
        }

        String oldRaw = MetadataConfig.MOD_VERSION;
        String currentRaw = metadata.getVersion().getFriendlyString();
        MetadataConfig.MOD_VERSION = currentRaw;

        Optional<SemanticVersion> oldVersion = VersionSupport.parseModVersion(oldRaw);
        Optional<SemanticVersion> currentVersion = VersionSupport.parseModVersion(currentRaw);
        if (oldVersion.isPresent() && currentVersion.isPresent()
                && VersionSupport.isSignificantUpgrade(oldVersion.get(), currentVersion.get())) {
            MetadataConfig.SIGNIFICANT_VERSION_UPGRADE = true;
        }

        ConfigUtil.scheduleConfigSave();
    }

    /**
     * Checks configured {@link UpdateReleaseSource} providers in priority order with failover.
     * Concurrent invocations share the active in-flight future (single-flight guard).
     */
    public @NotNull CompletableFuture<CheckOutcome> checkForUpdates(boolean manual, boolean allowAutoInstall) {
        return checkForUpdatesInternal(manual, allowAutoInstall, true);
    }

    private @NotNull CompletableFuture<CheckOutcome> checkForUpdatesInternal(
            boolean manual,
            boolean allowAutoInstall,
            boolean announceAvailable
    ) {
        CompletableFuture<CheckOutcome> created = new CompletableFuture<>();
        while (true) {
            CompletableFuture<CheckOutcome> existing = inFlightCheck.get();
            if (existing != null && !existing.isDone()) {
                return existing;
            }
            if (inFlightCheck.compareAndSet(existing, created)) {
                break;
            }
        }
        created.whenComplete((ignored, error) -> inFlightCheck.compareAndSet(created, null));

        Instant startedAt = clock.instant();
        state.set(new State.Checking(startedAt));

        CompletableFuture.runAsync(() -> executeCheck(manual, allowAutoInstall, announceAvailable, created), BazaarUtilsWorkerExecutor.io())
                .whenComplete((ignored, error) -> {
                    if (error != null && !created.isDone()) {
                        Throwable cause = unwrap(error);
                        String message = describeThrowable(cause);
                        state.set(new State.Failed(message, clock.instant()));
                        PlayerChat.errorSilent(
                                LOG,
                                ErrorSource.of("update/manager/check", TOPIC),
                                "Update check failed unexpectedly",
                                cause,
                                ErrorReport.create()
                                        .field("manual", manual));
                        created.complete(new CheckOutcome.Failed(message));
                    }
                });

        return created;
    }

    /**
     * Downloads, verifies, and stages the available update (or checks first if none is cached).
     */
    public @NotNull CompletableFuture<InstallOutcome> installAvailableUpdate() {
        State current = state.get();
        if (current instanceof State.Staged staged) {
            InstallOutcome outcome = new InstallOutcome.AlreadyStaged(staged.release());
            PlayerChat.info("Update " + staged.release().version().getFriendlyString() + " is already staged. Restart to apply.");
            return CompletableFuture.completedFuture(outcome);
        }

        if (current instanceof State.Available available) {
            return installRelease(available.release(), true);
        }

        return checkForUpdatesInternal(false, false, false).thenCompose(checkOutcome -> {
            if (checkOutcome instanceof CheckOutcome.Available available) {
                return installRelease(available.release(), true);
            }
            if (checkOutcome instanceof CheckOutcome.UpToDate) {
                PlayerChat.info("Bazaar Utils is already up to date.");
                return CompletableFuture.completedFuture(new InstallOutcome.Failed("Already up to date"));
            }
            if (checkOutcome instanceof CheckOutcome.Skipped skipped) {
                PlayerChat.info(skipped.reason());
                return CompletableFuture.completedFuture(new InstallOutcome.Failed(skipped.reason()));
            }
            CheckOutcome.Failed failed = (CheckOutcome.Failed) checkOutcome;
            PlayerChat.warn("Could not check for updates: " + failed.reason());
            return CompletableFuture.completedFuture(new InstallOutcome.Failed(failed.reason()));
        });
    }

    // ── Diagnostics ───────────────────────────────────────────────────────

    public static final @NotNull DebugDumpTopic TOPIC =
            DebugDumpTopic.of("system/updates", "Updates");

    @DebugDump
    public static @NotNull DebugDumpEntry debugDump(@NotNull UpdateManager manager) {
        return DebugDumpEntry.live(TOPIC, dump -> {
            VersionSupport.Installation install = manager.installation();
            UpdateChannel channelOverride = Debug.CHANNEL_OVERRIDE.get();
            UpdateRelease.SourceId sourceOverride = Debug.SOURCE_OVERRIDE.get();
            String sourcesText = manager.sources().stream()
                    .map(source -> source.id().describe())
                    .collect(Collectors.joining(" -> "));
            if (sourcesText.isEmpty()) sourcesText = "none";
            if (sourceOverride != null) {
                sourcesText += " (override=" + sourceOverride.describe() + ")";
            }

            dump.field("Installation", "%s (MC %s, origin=%s, installable=%s)".formatted(
                            install.modVersion().getFriendlyString(),
                            install.minecraftVersion().getFriendlyString(),
                            install.originKind(),
                            install.isInstallable()))
                    .field("Location", install.jarPath() != null
                            ? FabricEnvironment.sanitizePath(install.jarPath())
                            : Objects.requireNonNullElse(install.nonInstallableReason(), "unavailable"))
                    .field("Channel", "effective=%s (configured=%s, override=%s)".formatted(
                            manager.effectiveChannel(),
                            manager.configuredChannel(),
                            channelOverride != null ? channelOverride : "none"))
                    .field("Auto-Update", BUConfig.AUTOMATIC_UPDATES_TOGGLE)
                    .field("Sources", sourcesText)
                    .field("State", manager.state().describe());
        });
    }

    // ── Internal Check & Install Pipeline ─────────────────────────────────

    private void executeCheck(
            boolean manual,
            boolean allowAutoInstall,
            boolean announceAvailable,
            @NotNull CompletableFuture<CheckOutcome> promise
    ) {
        VersionSupport.Installation install = installationSupplier.get();
        UpdateChannel channel = configuredChannel();
        boolean forceOutdated = Debug.ALWAYS_OUTDATED.get();

        List<UpdateReleaseSource> orderedSources = selectSources();
        if (orderedSources.isEmpty()) {
            String reason = "No update sources configured";
            state.set(new State.Failed(reason, clock.instant()));
            if (manual) {
                PlayerChat.warn(reason);
            }
            promise.complete(new CheckOutcome.Failed(reason));
            return;
        }

        fetchWithFailover(orderedSources, 0, install.minecraftVersion(), null)
                .whenComplete((result, error) -> {
                    if (error != null) {
                        Throwable cause = unwrap(error);
                        String reason = describeThrowable(cause);
                        LOG.warn("All update sources failed: {}", reason, cause);
                        state.set(new State.Failed(reason, clock.instant()));
                        if (manual) {
                            PlayerChat.warn("Update check failed: " + reason);
                        }
                        promise.complete(new CheckOutcome.Failed(reason));
                        return;
                    }

                    Optional<UpdateRelease> best = UpdateRelease.selectBest(
                            install.modVersion(),
                            install.minecraftVersion(),
                            channel,
                            result.releases(),
                            forceOutdated
                    );

                    Instant now = clock.instant();
                    if (best.isEmpty()) {
                        state.set(new State.UpToDate(result.sourceId(), now));
                        if (manual) {
                            PlayerChat.info("Bazaar Utils is up to date (" + install.modVersion().getFriendlyString() + ").");
                        }
                        promise.complete(new CheckOutcome.UpToDate(result.sourceId()));
                        return;
                    }

                    UpdateRelease candidate = best.get();
                    state.set(new State.Available(candidate, now));

                    if (allowAutoInstall) {
                        installRelease(candidate, manual)
                                .whenComplete((installOutcome, installError) -> {
                                    if (installError != null) {
                                        LOG.warn("Auto-install failed for {}", candidate.describe(), installError);
                                    }
                                    promise.complete(new CheckOutcome.Available(candidate));
                                });
                    } else {
                        if (announceAvailable) {
                            deliverOrQueue(manual, buildAvailableNotice(candidate, null));
                        }
                        promise.complete(new CheckOutcome.Available(candidate));
                    }
                });
    }

    private @NotNull CompletableFuture<InstallOutcome> installRelease(
            @NotNull UpdateRelease release,
            boolean manual
    ) {
        CompletableFuture<InstallOutcome> created = new CompletableFuture<>();
        while (true) {
            CompletableFuture<InstallOutcome> existing = inFlightInstall.get();
            if (existing != null && !existing.isDone()) {
                return existing;
            }
            if (inFlightInstall.compareAndSet(existing, created)) {
                break;
            }
        }
        created.whenComplete((ignored, error) -> inFlightInstall.compareAndSet(created, null));

        VersionSupport.Installation install = installationSupplier.get();
        boolean dryRun = Debug.DRY_RUN_INSTALL.get();
        boolean forceOutdated = Debug.ALWAYS_OUTDATED.get();

        if (release.artifact() == null) {
            InstallOutcome outcome = new InstallOutcome.NotInstallable("Release has no downloadable JAR asset");
            state.set(new State.Available(release, clock.instant()));
            deliverOrQueue(manual, buildAvailableNotice(release, "Auto-install skipped: " + outcome.describe()));
            created.complete(outcome);
            return created;
        }

        if (!dryRun && !install.isInstallable()) {
            String reason = Objects.requireNonNullElse(install.nonInstallableReason(), "Installation is not replaceable");
            InstallOutcome outcome = new InstallOutcome.NotInstallable(reason);
            state.set(new State.Available(release, clock.instant()));
            deliverOrQueue(manual, buildAvailableNotice(release, "Auto-install unavailable: " + reason));
            created.complete(outcome);
            return created;
        }

        state.set(new State.Downloading(release, clock.instant()));
        UpdateRelease.Artifact artifact = release.artifact();
        UpdateRelease.Algorithm digestAlgo = artifact.expectedDigest() != null
                ? artifact.expectedDigest().algorithm()
                : null;

        Path tempJar;
        try {
            tempJar = Files.createTempFile("bazaarutils-update-", ".jar");
        } catch (IOException exception) {
            InstallOutcome outcome = new InstallOutcome.Failed("Failed to create temp download file: " + exception.getMessage());
            state.set(new State.Available(release, clock.instant()));
            deliverOrQueue(manual, buildAvailableNotice(release, "Download failed: " + exception.getMessage()));
            created.complete(outcome);
            return created;
        }

        httpClient.downloadToFile(artifact.downloadUrl(), tempJar, digestAlgo)
                .thenApply(downloaded -> installer.stage(
                        release,
                        install,
                        downloaded.path(),
                        downloaded.digestHex(),
                        forceOutdated,
                        dryRun
                ))
                .whenComplete((outcome, error) -> {
                    deleteQuietly(tempJar);
                    if (error != null) {
                        Throwable cause = unwrap(error);
                        String reason = describeThrowable(cause);
                        LOG.warn("Failed to download update {}", release.describe(), cause);
                        state.set(new State.Available(release, clock.instant()));
                        deliverOrQueue(manual, buildAvailableNotice(release, "Download failed: " + reason));
                        created.complete(new InstallOutcome.Failed(reason));
                    } else {
                        handleInstallOutcome(release, outcome, manual);
                        created.complete(outcome);
                    }
                });

        return created;
    }

    private void handleInstallOutcome(
            @NotNull UpdateRelease release,
            @NotNull InstallOutcome outcome,
            boolean manual
    ) {
        Instant now = clock.instant();
        switch (outcome) {
            case InstallOutcome.Staged staged -> {
                state.set(new State.Staged(staged.release(), staged.targetJar(), now));
                deliverOrQueue(manual, buildStagedNotice(staged.release()));
            }
            case InstallOutcome.AlreadyStaged already -> {
                deliverOrQueue(manual, buildStagedNotice(already.release()));
            }
            case InstallOutcome.DryRunVerified verified -> {
                state.set(new State.Available(verified.release(), now));
                deliverOrQueue(manual, Component.literal(
                        "Dry-run verified " + verified.verifiedVersion() + " (no JAR swap scheduled)."
                ).withStyle(ChatFormatting.GREEN));
            }
            case InstallOutcome.NotInstallable notInstallable -> {
                state.set(new State.Available(release, now));
                deliverOrQueue(manual, buildAvailableNotice(release, "Auto-install unavailable: " + notInstallable.reason()));
            }
            case InstallOutcome.VerificationFailed failed -> {
                state.set(new State.Available(release, now));
                LOG.warn("Rejected downloaded update {}: {}", release.describe(), failed.reason());
                deliverOrQueue(manual, buildAvailableNotice(release, "Verification failed: " + failed.reason()));
            }
            case InstallOutcome.Failed failed -> {
                state.set(new State.Available(release, now));
                deliverOrQueue(manual, buildAvailableNotice(release, "Install failed: " + failed.reason()));
            }
        }
    }

    private @NotNull CompletableFuture<FetchResult> fetchWithFailover(
            @NotNull List<UpdateReleaseSource> orderedSources,
            int index,
            @NotNull SemanticVersion minecraftVersion,
            @Nullable Throwable lastError
    ) {
        if (index >= orderedSources.size()) {
            Throwable failure = lastError != null ? lastError : new IllegalStateException("No update sources succeeded");
            return CompletableFuture.failedFuture(failure);
        }

        UpdateReleaseSource source = orderedSources.get(index);
        return source.fetchReleases(minecraftVersion)
                .thenApply(releases -> new FetchResult(source.id(), releases))
                .exceptionallyCompose(error -> {
                    Throwable cause = unwrap(error);
                    LOG.warn("Update source {} failed; trying next fallback if available: {}",
                            source.id().describe(), describeThrowable(cause), cause);
                    return fetchWithFailover(orderedSources, index + 1, minecraftVersion, cause);
                });
    }

    private @NotNull List<UpdateReleaseSource> selectSources() {
        UpdateRelease.SourceId override = Debug.SOURCE_OVERRIDE.get();
        if (override == null) {
            return sources;
        }
        return sources.stream()
                .filter(source -> source.id() == override)
                .toList();
    }

    // ── Chat Delivery & Formatting ────────────────────────────────────────

    private void deliverOrQueue(boolean manual, @NotNull Component message) {
        if (manual || isPlayerInWorld()) {
            sessionNoticeDelivered.set(true);
            pendingSessionNotice.set(null);
            PlayerChat.info(message);
        } else {
            pendingSessionNotice.set(message);
        }
    }

    private static boolean isPlayerInWorld() {
        Minecraft client = Minecraft.getInstance();
        return client != null && client.player != null;
    }

    private static @NotNull Component buildAvailableNotice(
            @NotNull UpdateRelease release,
            @Nullable String detail
    ) {
        MutableComponent text = Component.literal(
                "Update available: " + release.version().getFriendlyString() + " "
        ).withStyle(ChatFormatting.GREEN);

        text.append(openLinkButton(release.source(), release.pageUrl()));

        if (detail == null && release.artifact() != null) {
            text.append(Component.literal(" "));
            text.append(installButton());
        } else if (detail != null) {
            text.append(Component.literal("\n" + detail).withStyle(ChatFormatting.GRAY));
        }

        return text;
    }

    private static @NotNull Component buildStagedNotice(@NotNull UpdateRelease release) {
        return Component.literal(
                "Update " + release.version().getFriendlyString() + " downloaded and verified! Restart to apply. "
        ).withStyle(ChatFormatting.GREEN)
                .append(openLinkButton(release.source(), release.pageUrl()));
    }

    public static @NotNull Component openLinkButton(@NotNull UpdateRelease.SourceId source, @NotNull URI pageUrl) {
        return Component.literal("[Open " + source.describe() + "]")
                .withStyle(style -> style
                        .withBold(true)
                        .withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent.OpenUrl(pageUrl))
                        .withHoverEvent(new HoverEvent.ShowText(Component.literal(pageUrl.toString()))));
    }

    private static @NotNull Component installButton() {
        return Component.literal("[Install]")
                .withStyle(style -> style
                        .withBold(true)
                        .withColor(ChatFormatting.YELLOW)
                        .withClickEvent(new ClickEvent.RunCommand("/bu update install"))
                        .withHoverEvent(new HoverEvent.ShowText(
                                Component.literal("Download, verify, and stage update for next restart")
                        )));
    }

    private static @NotNull Throwable unwrap(@NotNull Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null
                && (current instanceof CompletionException
                || current instanceof ExecutionException)) {
            current = current.getCause();
        }
        return current;
    }

    private static @NotNull String describeThrowable(@NotNull Throwable throwable) {
        String message = throwable.getMessage();
        return (message != null && !message.isBlank()) ? message : throwable.getClass().getSimpleName();
    }

    private static void deleteQuietly(@NotNull Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best-effort cleanup.
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record FetchResult(
            @NotNull UpdateRelease.SourceId sourceId,
            @NotNull List<UpdateRelease> releases
    ) {}

    public sealed interface State extends Describable permits
            State.Idle,
            State.Checking,
            State.UpToDate,
            State.Available,
            State.Downloading,
            State.Staged,
            State.Failed {

        record Idle() implements State {
            @Override
            public @NotNull String describe() {
                return "Idle";
            }
        }

        record Checking(@NotNull Instant startedAt) implements State {
            @Override
            public @NotNull String describe() {
                return "Checking (since " + startedAt + ")";
            }
        }

        record UpToDate(@NotNull UpdateRelease.SourceId source, @NotNull Instant checkedAt) implements State {
            @Override
            public @NotNull String describe() {
                return "UpToDate via " + source.describe() + " at " + checkedAt;
            }
        }

        record Available(@NotNull UpdateRelease release, @NotNull Instant checkedAt) implements State {
            @Override
            public @NotNull String describe() {
                return "Available: " + release.describe();
            }
        }

        record Downloading(@NotNull UpdateRelease release, @NotNull Instant startedAt) implements State {
            @Override
            public @NotNull String describe() {
                return "Downloading: " + release.describe();
            }
        }

        record Staged(
                @NotNull UpdateRelease release,
                @NotNull Path targetJar,
                @NotNull Instant stagedAt
        ) implements State {
            @Override
            public @NotNull String describe() {
                return "Staged: " + release.describe() + " -> " + FabricEnvironment.sanitizePath(targetJar);
            }
        }

        record Failed(@NotNull String reason, @NotNull Instant failedAt) implements State {
            @Override
            public @NotNull String describe() {
                return "Failed: " + reason + " at " + failedAt;
            }
        }
    }

    public sealed interface CheckOutcome extends Describable permits
            CheckOutcome.UpToDate,
            CheckOutcome.Available,
            CheckOutcome.Skipped,
            CheckOutcome.Failed {

        record UpToDate(@NotNull UpdateRelease.SourceId source) implements CheckOutcome {
            @Override
            public @NotNull String describe() {
                return "UpToDate via " + source.describe();
            }
        }

        record Available(@NotNull UpdateRelease release) implements CheckOutcome {
            @Override
            public @NotNull String describe() {
                return "Available: " + release.describe();
            }
        }

        record Skipped(@NotNull String reason) implements CheckOutcome {
            @Override
            public @NotNull String describe() {
                return "Skipped: " + reason;
            }
        }

        record Failed(@NotNull String reason) implements CheckOutcome {
            @Override
            public @NotNull String describe() {
                return "Failed: " + reason;
            }
        }
    }

    public sealed interface InstallOutcome extends Describable permits
            InstallOutcome.Staged,
            InstallOutcome.AlreadyStaged,
            InstallOutcome.DryRunVerified,
            InstallOutcome.NotInstallable,
            InstallOutcome.VerificationFailed,
            InstallOutcome.Failed {

        record Staged(
                @NotNull UpdateRelease release,
                @NotNull Path replacedJar,
                @NotNull Path targetJar
        ) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return "Staged " + release.describe();
            }
        }

        record AlreadyStaged(@NotNull UpdateRelease release) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return "Already staged " + release.describe();
            }
        }

        record DryRunVerified(@NotNull UpdateRelease release, @NotNull String verifiedVersion) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return "Dry-run verified " + verifiedVersion;
            }
        }

        record NotInstallable(@NotNull String reason) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return reason;
            }
        }

        record VerificationFailed(@NotNull String reason) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return reason;
            }
        }

        record Failed(@NotNull String reason) implements InstallOutcome {
            @Override
            public @NotNull String describe() {
                return reason;
            }
        }
    }

    /** Developer overrides for update checks and dry-run install verification. */
    public static final class Debug {
        @DeveloperTool
        public static final DebugSelect<UpdateRelease.SourceId> SOURCE_OVERRIDE = DeveloperTools.nullableSelect(
                "update/source",
                "Forces a specific update release source instead of Modrinth -> GitHub failover.",
                UpdateRelease.SourceId.class
        );

        @DeveloperTool
        public static final DebugSelect<UpdateChannel> CHANNEL_OVERRIDE = DeveloperTools.nullableSelect(
                "update/channel_override",
                "Overrides BUConfig.UPDATE_CHANNEL for update checks.",
                UpdateChannel.class
        );

        @DeveloperTool
        public static final DebugToggle ALWAYS_OUTDATED = DeveloperTools.toggle(
                "update/always_outdated",
                "Treats the installed Bazaar Utils version as outdated during update checks."
        );

        @DeveloperTool
        public static final DebugToggle ALLOW_IN_DEV = DeveloperTools.toggle(
                "update/allow_in_dev",
                "Allows automatic startup update checks inside a development environment."
        );

        @DeveloperTool
        public static final DebugToggle DRY_RUN_INSTALL = DeveloperTools.toggle(
                "update/dry_run_install",
                "Downloads and verifies updates without arming the post-exit JAR swap hook."
        );

        private Debug() {}
    }
}
