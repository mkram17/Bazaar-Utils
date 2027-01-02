package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.core.Describable;

import net.fabricmc.loader.api.SemanticVersion;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Normalized release candidate returned by an {@link UpdateReleaseSource}.
 */
@NullMarked
public record UpdateRelease(
        SourceId source,
        SemanticVersion version,
        String displayName,
        UpdateChannel.Tier tier,
        Set<SemanticVersion> supportedMcVersions,
        URI pageUrl,
        @Nullable Artifact artifact
) implements Describable {
    public UpdateRelease {
        supportedMcVersions = Set.copyOf(supportedMcVersions);
    }

    @Override
    public String describe() {
        return displayName + " [" + source.describe() + ", " + tier + "]";
    }

    /**
     * Pure deterministic update selector: enforces allowed release tiers, exact Minecraft version
     * matching (no discontinued-MC nudge), and strict SemVer 2.0.0 precedence (never {@code publishedAt}).
     */
    public static Optional<UpdateRelease> selectBest(
            SemanticVersion currentModVersion,
            SemanticVersion currentMcVersion,
            UpdateChannel channel,
            List<UpdateRelease> candidates,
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

        private final String displayName;
        private final String serializedName = name().toLowerCase(Locale.ROOT);

        SourceId(String displayName) {
            this.displayName = displayName;
        }

        @Override
        public String describe() {
            return displayName;
        }

        @Override
        public String getSerializedName() {
            return serializedName;
        }
    }

    public record Artifact(
            String fileName,
            URI downloadUrl,
            @Nullable Digest expectedDigest,
            long sizeBytes
    ) {}

    public record Digest(
            Algorithm algorithm,
            String hex
    ) {}

    public enum Algorithm implements StringRepresentable {
        SHA_512("SHA-512"),
        SHA_256("SHA-256");

        private final String jcaName;

        Algorithm(String jcaName) {
            this.jcaName = jcaName;
        }

        public String jcaName() {
            return jcaName;
        }

        @Override
        public String getSerializedName() {
            return jcaName;
        }
    }
}
