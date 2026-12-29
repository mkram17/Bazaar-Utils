package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.core.Describable;
import net.fabricmc.loader.api.SemanticVersion;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Normalized release candidate returned by an {@link UpdateReleaseSource}.
 */
public record UpdateRelease(
        @NotNull SourceId source,
        @NotNull SemanticVersion version,
        @NotNull String displayName,
        @NotNull UpdateChannel.Tier tier,
        @NotNull Set<SemanticVersion> supportedMcVersions,
        @NotNull URI pageUrl,
        @Nullable Artifact artifact
) implements Describable {
    public UpdateRelease {
        supportedMcVersions = Set.copyOf(supportedMcVersions);
    }

    @Override
    public @NotNull String describe() {
        return displayName + " [" + source.describe() + ", " + tier + "]";
    }

    /**
     * Pure deterministic update selector: enforces allowed release tiers, exact Minecraft version
     * matching (no discontinued-MC nudge), and strict SemVer 2.0.0 precedence (never {@code publishedAt}).
     */
    public static @NotNull Optional<UpdateRelease> selectBest(
            @NotNull SemanticVersion currentModVersion,
            @NotNull SemanticVersion currentMcVersion,
            @NotNull UpdateChannel channel,
            @NotNull List<UpdateRelease> candidates,
            boolean forceOutdated
    ) {
        Set<UpdateChannel.Tier> allowedTiers = channel.allowedTiers(currentModVersion);

        return candidates.stream()
                .filter(candidate -> allowedTiers.contains(candidate.tier()))
                .filter(candidate -> candidate.supportedMcVersions().stream()
                        .anyMatch(mc -> VersionSupport.isSameMinecraftVersion(mc, currentMcVersion)))
                .filter(candidate -> forceOutdated || VersionSupport.isNewer(candidate.version(), currentModVersion))
                .max(Comparator.comparing(UpdateRelease::version)
                        .thenComparing(candidate -> candidate.artifact() != null));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    public enum SourceId implements Describable, StringRepresentable {
        MODRINTH("Modrinth"),
        GITHUB("GitHub");

        private final @NotNull String displayName;
        private final @NotNull String serializedName = name().toLowerCase(Locale.ROOT);

        SourceId(@NotNull String displayName) {
            this.displayName = displayName;
        }

        @Override
        public @NotNull String describe() {
            return displayName;
        }

        @Override
        public @NotNull String getSerializedName() {
            return serializedName;
        }
    }

    public record Artifact(
            @NotNull String fileName,
            @NotNull URI downloadUrl,
            @Nullable Digest expectedDigest,
            long sizeBytes
    ) {}

    public record Digest(
            @NotNull Algorithm algorithm,
            @NotNull String hex
    ) {}

    public enum Algorithm implements StringRepresentable {
        SHA_512("SHA-512"),
        SHA_256("SHA-256");

        private final @NotNull String jcaName;

        Algorithm(@NotNull String jcaName) {
            this.jcaName = jcaName;
        }

        public @NotNull String jcaName() {
            return jcaName;
        }

        @Override
        public @NotNull String getSerializedName() {
            return jcaName;
        }
    }
}
