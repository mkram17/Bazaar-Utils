package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.features.dev.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.bazaar.PlayerAccountUpgrades;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.storage.RetentionPolicy;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.github.mkram17.bazaarutils.utils.storage.profile.PagedProfileStorage;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.profile.profile.ProfileAPI;
import tech.thatgravyboat.skyblockapi.helpers.McPlayer;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugSelect;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Every small, standalone per-(player, profile) fact the mod tracks that isn't a
 * growing collection, bundled into one file rather than one file per flag.
 */
public final class ProfileFlagsStorage {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(ProfileFlagsStorage.class);

    @DeveloperTool
    public static final DebugSelect<Boolean> FORCE_COOP = DeveloperTools.nullableSelect(
            "profile/force_coop",
            "Overrides whether the current SkyBlock profile is treated as a co-op.",
            List.of(true, false),
            String::valueOf
    );

    public static @Nullable Boolean getCoopOverride() {
        return FORCE_COOP.get();
    }

    @DeveloperTool
    public static final DebugSelect<PlayerAccountUpgrades.BazaarFlipper> FORCE_FLIPPER_TIER = DeveloperTools.nullableSelect(
            "profile/force_bazaar_flipper_tier",
            "Overrides the detected Bazaar Flipper account upgrade tier.",
            PlayerAccountUpgrades.BazaarFlipper.class
    );

    public static @Nullable PlayerAccountUpgrades.BazaarFlipper getFlipperTierOverride() {
        return FORCE_FLIPPER_TIER.get();
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = DebugDumpProvider.of(DebugDumpTopic.PROFILE, 30, ProfileFlagsStorage::buildDebugDump);


    public static @NotNull DebugDumpBuilder.RootDump buildDebugDump() {
        String playerName = McPlayer.INSTANCE.getName();
        if (playerName == null || playerName.isBlank()) playerName = "<none>";

        Optional<ProfileKey> keyOpt = ProfileKey.current();
        String profileLabel = playerName + " / " + keyOpt.map(ProfileKey::profileName).orElse("<none>");

        DebugDumpBuilder.RootDump root = DebugDumpBuilder.root("Bazaar Utils - Profile");
        root.field("Profile", profileLabel);

        Boolean coopOverrideVal = getCoopOverride();
        Object coopOverride = Objects.requireNonNullElse(coopOverrideVal, "none");
        PlayerAccountUpgrades.BazaarFlipper tierOverrideVal = getFlipperTierOverride();
        Object tierOverride = Objects.requireNonNullElse(tierOverrideVal, "none");

        if (keyOpt.isPresent()) {
            ProfileKey key = keyOpt.get();
            Optional<Data> storedOpt = peek(key);
            Data stored = storedOpt.orElse(Data.DEFAULT);
            String storedTag = storedOpt.isPresent() ? String.valueOf(stored.isCoop()) : "unloaded";

            boolean coopLive = ProfileAPI.INSTANCE.getCoop();
            boolean coopEffective = coopOverrideVal != null ? coopOverrideVal : (stored.isCoop() || coopLive);
            PlayerAccountUpgrades.BazaarFlipper effectiveTier = tierOverrideVal != null ? tierOverrideVal : stored.bazaarFlipperTier();

            root.field("Co-op", "effective=%s (stored=%s, live=%s, override=%s)".formatted(coopEffective, storedTag, coopLive, coopOverride))
                    .field("Bazaar Flipper", "effective=%s [%s, %d orders] (stored=%s, override=%s)".formatted(
                            effectiveTier.name(),
                            effectiveTier.getBaseTax().format(),
                            effectiveTier.getMaxBazaarOrders(),
                            storedOpt.isPresent() ? stored.bazaarFlipperTier().name() : "unloaded",
                            tierOverride));
        } else {
            root.field("Profile Data", "not loaded");
            if (coopOverrideVal != null || tierOverrideVal != null) {
                root.field("Profile Overrides", "coop=%s, flipperTier=%s".formatted(coopOverride, tierOverride));
            }
        }

        return root;
    }

    private ProfileFlagsStorage() {}

    /**
     * Immutable snapshot of one profile's stored flags.
     * {@code isCoop} only ever moves {@code false → true} — see {@link #markObservedCoop}.
     * {@code bazaarFlipperTier} can move to any observed tier — see {@link #markBazaarFlipperTier}.
     */
    public record Data(boolean isCoop, @NotNull PlayerAccountUpgrades.BazaarFlipper bazaarFlipperTier) {
        public static final Data DEFAULT = new Data(false, PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED);

        static final Codec<Data> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.BOOL.fieldOf("isCoop").forGetter(Data::isCoop),
                PlayerAccountUpgrades.BazaarFlipper.CODEC
                        .optionalFieldOf("bazaarFlipperTier", PlayerAccountUpgrades.BazaarFlipper.NOT_UPGRADED)
                        .forGetter(Data::bazaarFlipperTier)
        ).apply(instance, Data::new));
    }

    /** Schema version 0; eager-loaded, resident, quarantine corrupted files. */
    private static final PagedProfileStorage<Data> STORAGE = new PagedProfileStorage<>(
            0,
            "bazaar_flags",
            () -> Data.DEFAULT,
            (v) -> Data.CODEC,
            new StoragePolicy(new RetentionPolicy.Resident(), StoragePolicy.LoadPolicy.EAGER, StoragePolicy.CorruptionPolicy.QUARANTINE)
    );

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
}
