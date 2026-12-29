package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.config.util.api.TranslatableEnum;
import com.github.mkram17.bazaarutils.utils.codecs.CodecUtils;
import net.fabricmc.loader.api.SemanticVersion;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * User-selectable update channel stored in {@code BUConfig}.
 *
 * <p>{@link #AUTO} derives the effective channel from the installed mod version's prerelease key.
 */
public enum UpdateChannel implements TranslatableEnum {
    AUTO,
    STABLE,
    BETA,
    ALPHA;

    private static final Set<Tier> STABLE_TIERS = Collections.unmodifiableSet(EnumSet.of(Tier.STABLE));
    private static final Set<Tier> BETA_TIERS = Collections.unmodifiableSet(EnumSet.of(Tier.STABLE, Tier.RC, Tier.BETA));
    private static final Set<Tier> ALPHA_TIERS = Collections.unmodifiableSet(EnumSet.allOf(Tier.class));

    @Override
    public @NotNull String translationPrefix() {
        return "bazaarutils.update.channel";
    }

    /** Resolves {@link #AUTO} against {@code installedVersion}; explicit channels return themselves. */
    public @NotNull UpdateChannel resolveEffective(@NotNull SemanticVersion installedVersion) {
        if (this != AUTO) {
            return this;
        }
        return switch (Tier.fromSemanticVersion(installedVersion)) {
            case STABLE -> STABLE;
            case RC, BETA -> BETA;
            case ALPHA -> ALPHA;
        };
    }

    /** Returns the set of release tiers eligible for updates under this channel. */
    public @NotNull Set<Tier> allowedTiers(@NotNull SemanticVersion installedVersion) {
        return switch (resolveEffective(installedVersion)) {
            case STABLE -> STABLE_TIERS;
            case BETA -> BETA_TIERS;
            case ALPHA -> ALPHA_TIERS;
            case AUTO -> throw new AssertionError("resolveEffective never returns AUTO");
        };
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /**
     * Stability classification for a concrete release, ordered from most stable to least stable.
     */
    public enum Tier implements StringRepresentable {
        STABLE,
        RC,
        BETA,
        ALPHA;

        public static final @NotNull StringRepresentable.EnumCodec<Tier> CODEC =
                CodecUtils.stringRepresentableCodec(Tier::values);

        private final @NotNull String serializedName = name().toLowerCase(Locale.ROOT);

        @Override
        public @NotNull String getSerializedName() {
            return serializedName;
        }

        /**
         * Classifies a {@link SemanticVersion} from its prerelease key.
         * Unknown prerelease tags default to {@link #ALPHA} so they never leak to {@link #STABLE}.
         */
        public static @NotNull Tier fromSemanticVersion(@NotNull SemanticVersion version) {
            Optional<String> prerelease = version.getPrereleaseKey();
            if (prerelease.isEmpty()) {
                return STABLE;
            }
            String key = prerelease.get().toLowerCase(Locale.ROOT);
            if (key.startsWith("rc")) {
                return RC;
            }
            if (key.startsWith("beta")) {
                return BETA;
            }
            if (key.startsWith("alpha")) {
                return ALPHA;
            }
            return ALPHA;
        }

        /**
         * Combines Modrinth's {@code version_type} with the parsed SemVer prerelease key,
         * picking the more conservative (less stable) tier so a beta tagged as {@code release}
         * on Modrinth still stays on the beta channel.
         */
        public static @NotNull Tier fromModrinthType(@Nullable String versionType, @NotNull SemanticVersion version) {
            Tier semverTier = fromSemanticVersion(version);
            if (versionType == null || versionType.isBlank()) {
                return semverTier;
            }
            String normalized = versionType.trim().toLowerCase(Locale.ROOT);
            Tier platformTier = "release".equals(normalized)
                    ? STABLE
                    : CODEC.byName(normalized, ALPHA);
            return moreConservative(semverTier, platformTier);
        }

        /**
         * Classifies a GitHub release from its tag version and {@code prerelease} flag.
         * A release flagged as pre-release on GitHub is never classified as {@link #STABLE}.
         */
        public static @NotNull Tier fromGithubRelease(@NotNull SemanticVersion version, boolean githubPrerelease) {
            Tier semverTier = fromSemanticVersion(version);
            if (githubPrerelease && semverTier == STABLE) {
                return BETA;
            }
            return semverTier;
        }

        private static @NotNull Tier moreConservative(@NotNull Tier a, @NotNull Tier b) {
            return a.ordinal() >= b.ordinal() ? a : b;
        }
    }
}
