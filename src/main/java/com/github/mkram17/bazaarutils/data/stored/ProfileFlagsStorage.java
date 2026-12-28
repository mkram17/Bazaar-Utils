package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.DefaultEnum;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.storage.RetentionPolicy;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.github.mkram17.bazaarutils.utils.storage.profile.PagedProfileStorage;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.profile.profile.ProfileAPI;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;

import java.util.Optional;

/**
 * Every small, standalone per-(player, profile) fact the mod tracks that isn't a
 * growing collection, bundled into one file rather than one file per flag.
 */
public final class ProfileFlagsStorage {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ProfileFlagsStorage.class);

    /** Schema version 0; eager-loaded, resident, quarantine corrupted files. */
    private static final PagedProfileStorage<Data> STORAGE = new PagedProfileStorage<>(
            0,
            "bazaar_flags",
            () -> Data.DEFAULT,
            ignoredVersion -> ProfileFlagsStorageCodec.Data.CODEC,
            new StoragePolicy(
                    new RetentionPolicy.Resident(),
                    StoragePolicy.LoadPolicy.EAGER,
                    StoragePolicy.CorruptionPolicy.QUARANTINE
            )
    );

    private ProfileFlagsStorage() {}

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns this profile's cached flags without triggering disk I/O, if already loaded. */
    public static @NotNull Optional<Data> peek(@NotNull ProfileKey key) {
        return STORAGE.peek(key.toIdentity());
    }

    /** Returns this profile's current flags. */
    public static @NotNull Data get(@NotNull ProfileKey key) {
        return STORAGE.get(key.toIdentity());
    }

    /**
     * Returns whether {@code key} is known to be a coop profile.
     *
     * <p>When {@code key} is the profile currently active, this checks
     * {@link ProfileAPI#getCoop()} directly and, if true, records it via
     * {@link #markObservedCoop} before returning — a live read is only possible
     * for the active profile, so any other profile falls back to whatever was
     * last persisted for it.
     */
    public static boolean isKnownCoop(@NotNull ProfileKey key) {
        Boolean override = FORCE_COOP.get();
        if (override != null) return override;

        if (key.isCurrent() && ProfileAPI.INSTANCE.getCoop()) {
            markObservedCoop(key);
            return true;
        }

        return get(key).isCoop();
    }

    /** Returns the effective {@link PlayerAccountUpgrades.BazaarFlipper} tier for {@code key}, applying dev overrides if active. */
    public static @NotNull PlayerAccountUpgrades.BazaarFlipper effectiveBazaarFlipperTier(@NotNull ProfileKey key) {
        PlayerAccountUpgrades.BazaarFlipper override = FORCE_FLIPPER_TIER.get();
        return override != null ? override : get(key).bazaarFlipperTier();
    }

    /**
     * Non-blocking counterpart to {@link #effectiveBazaarFlipperTier(ProfileKey)} for diagnostics:
     * returns any active override or the currently cached tier without triggering disk I/O.
     */
    public static @NotNull Optional<PlayerAccountUpgrades.BazaarFlipper> peekEffectiveBazaarFlipperTier(@NotNull ProfileKey key) {
        PlayerAccountUpgrades.BazaarFlipper override = FORCE_FLIPPER_TIER.get();
        if (override != null) return Optional.of(override);

        return peek(key).map(Data::bazaarFlipperTier);
    }

    /** Records this profile as coop. A no-op (does not mark dirty) once already recorded. */
    public static void markObservedCoop(@NotNull ProfileKey key) {
        if (STORAGE.replaceIfChanged(key.toIdentity(),
                current -> current.isCoop() ? current : new Data(true, current.bazaarFlipperTier()))) {
            LOG.info("[{}] Profile marked as co-op", key.profileName());
        }
    }

    /** Records this profile's currently observed {@code BazaarFlipper} tier. A no-op if unchanged. */
    public static void markBazaarFlipperTier(@NotNull ProfileKey key, @NotNull PlayerAccountUpgrades.BazaarFlipper tier) {
        STORAGE.replaceIfChanged(key.toIdentity(),
                current -> current.bazaarFlipperTier() == tier ? current : new Data(current.isCoop(), tier));
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    @DeveloperTool
    public static final DebugSelect<Boolean> FORCE_COOP = DeveloperTools.nullableBoolean(
            "profile/force_coop",
            "Overrides whether the current SkyBlock profile is treated as a co-op."
    );

    @DeveloperTool
    public static final DebugSelect<PlayerAccountUpgrades.BazaarFlipper> FORCE_FLIPPER_TIER = DeveloperTools.nullableSelect(
            "profile/force_bazaar_flipper_tier",
            "Overrides the detected Bazaar Flipper account upgrade tier.",
            PlayerAccountUpgrades.BazaarFlipper.class
    );

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpTopic.PROFILE.live(dump -> {
        String playerName = McPlayer.INSTANCE.getName();
        if (playerName == null || playerName.isBlank()) playerName = "<none>";

        Optional<ProfileKey> keyOpt = ProfileKey.current();
        String profileLabel = playerName + " / " + keyOpt.map(ProfileKey::profileName).orElse("<none>");
        Optional<Data> storedOpt = keyOpt.flatMap(ProfileFlagsStorage::peek);

        Boolean rawCoopOverride = FORCE_COOP.get();
        PlayerAccountUpgrades.BazaarFlipper rawTierOverride = FORCE_FLIPPER_TIER.get();
        Object coopOverride = rawCoopOverride != null ? rawCoopOverride : "none";
        Object tierOverride = rawTierOverride != null ? rawTierOverride : "none";

        dump.field("Profile", profileLabel);
        if (keyOpt.isEmpty()) {
            dump.field("Profile Data", "not loaded");
            if (rawCoopOverride != null || rawTierOverride != null) {
                dump.field("Profile Overrides", "coop=%s, flipperTier=%s".formatted(coopOverride, tierOverride));
            }
            return;
        }

        boolean coopLive = ProfileAPI.INSTANCE.getCoop();
        Data stored = storedOpt.orElse(Data.DEFAULT);
        String storedTag = storedOpt.isPresent() ? String.valueOf(stored.isCoop()) : "unloaded";
        boolean coopEffective = rawCoopOverride != null ? rawCoopOverride : (stored.isCoop() || coopLive);
        PlayerAccountUpgrades.BazaarFlipper effectiveTier = rawTierOverride != null ? rawTierOverride : stored.bazaarFlipperTier();

        dump.field("Co-op", "effective=%s (stored=%s, live=%s, override=%s)"
                        .formatted(coopEffective, storedTag, coopLive, coopOverride))
                .field("Bazaar Flipper", "effective=%s [%s, %d orders] (stored=%s, override=%s)".formatted(
                        effectiveTier.name(),
                        effectiveTier.getBaseTax().format(),
                        effectiveTier.getMaxBazaarOrders(),
                        storedOpt.isPresent() ? stored.bazaarFlipperTier().name() : "unloaded",
                        tierOverride));
    });

    // ── Nested Types ──────────────────────────────────────────────────────────

    /**
     * Immutable snapshot of one profile's stored flags.
     * {@code isCoop} only ever moves {@code false → true} — see {@link #markObservedCoop}.
     * {@code bazaarFlipperTier} can move to any observed tier — see {@link #markBazaarFlipperTier}.
     */
    @GenerateCodec
    public record Data(boolean isCoop, @DefaultEnum("NOT_UPGRADED") @NotNull PlayerAccountUpgrades.BazaarFlipper bazaarFlipperTier) {
        public static final Data DEFAULT = new Data(false, PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);
    }
}
