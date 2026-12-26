package com.github.mkram17.bazaarutils.utils.update;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.version.VersionComparisonOperator;
import net.fabricmc.loader.impl.game.minecraft.McVersionLookup;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic version, Minecraft version, and JAR installation helpers backed directly by Fabric Loader.
 */
public final class VersionSupport {
    private static final Pattern ASSET_MC_PATTERN = Pattern.compile(
            "(?:[-+.]mc)([0-9]+(?:\\.[0-9]+)+(?:-[A-Za-z0-9.]+)?)\\.jar$",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<String> NON_PRIMARY_JAR_SUFFIXES = List.of(
            "-sources.jar",
            "-javadoc.jar",
            "-dev.jar",
            "-plain.jar",
            "-api.jar"
    );

    private static final SemanticVersion FALLBACK_VERSION = parseUnchecked("0.0.0");

    private VersionSupport() {}

    // ── Version Parsing & Comparison ──────────────────────────────────────

    /** Parses a mod version string (with optional leading {@code v}/{@code V}) as SemVer. */
    public static @NotNull Optional<SemanticVersion> parseModVersion(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = stripLeadingV(raw.trim());
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(SemanticVersion.parse(trimmed));
        } catch (VersionParsingException ignored) {
            return Optional.empty();
        }
    }

    /**
     * Normalizes a Minecraft version string through Fabric's {@link McVersionLookup}
     * (falling back to direct SemVer parsing) so release/snapshot tokens compare uniformly.
     */
    public static @NotNull Optional<SemanticVersion> parseMinecraftVersion(@Nullable String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        String normalized = trimmed;
        try {
            String candidate = McVersionLookup.normalizeVersion(trimmed, McVersionLookup.getRelease(trimmed));
            if (candidate != null && !candidate.isBlank()) {
                normalized = candidate;
            }
        } catch (RuntimeException ignored) {
            // Fall back to direct SemanticVersion parsing for unconventional test/custom strings.
        }
        try {
            return Optional.of(SemanticVersion.parse(normalized));
        } catch (VersionParsingException ignored) {
            try {
                return Optional.of(SemanticVersion.parse(trimmed));
            } catch (VersionParsingException ignoredAgain) {
                return Optional.empty();
            }
        }
    }

    public static boolean isNewer(@NotNull SemanticVersion candidate, @NotNull SemanticVersion current) {
        return VersionComparisonOperator.GREATER.test(candidate, current);
    }

    public static boolean isSameMinecraftVersion(@NotNull SemanticVersion a, @NotNull SemanticVersion b) {
        return VersionComparisonOperator.EQUAL.test(a, b);
    }

    /**
     * Returns {@code true} only when {@code current} is strictly newer than {@code previous} and represents
     * either a major/minor bump or graduation from a prerelease to the matching stable release.
     */
    public static boolean isSignificantUpgrade(@NotNull SemanticVersion previous, @NotNull SemanticVersion current) {
        if (!VersionComparisonOperator.GREATER.test(current, previous)) {
            return false;
        }
        if (!VersionComparisonOperator.SAME_TO_NEXT_MINOR.test(current, previous)) {
            return true;
        }
        return previous.getPrereleaseKey().isPresent() && current.getPrereleaseKey().isEmpty();
    }

    // ── JAR Asset Matching ────────────────────────────────────────────────

    /**
     * Accepts runnable mod JARs and excludes companion/build artifacts
     * ({@code -sources.jar}, {@code -javadoc.jar}, {@code -dev.jar}, {@code -plain.jar}, {@code -api.jar}).
     */
    public static boolean isPrimaryModJar(@Nullable String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return false;
        }
        String lower = fileName.trim().toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".jar")) {
            return false;
        }
        for (String excluded : NON_PRIMARY_JAR_SUFFIXES) {
            if (lower.endsWith(excluded)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Extracts a normalized Minecraft version from a primary JAR asset name supporting
     * SkyHanni-style ({@code -mc26.2.jar}) and legacy ({@code +mc26.2.jar}, {@code .mc26.2.jar}) tags.
     */
    public static @NotNull Optional<SemanticVersion> extractMcVersionFromAssetName(@Nullable String fileName) {
        if (!isPrimaryModJar(fileName)) {
            return Optional.empty();
        }
        Matcher matcher = ASSET_MC_PATTERN.matcher(fileName.trim());
        if (!matcher.find()) {
            return Optional.empty();
        }
        return parseMinecraftVersion(matcher.group(1));
    }

    /** Extracts a normalized Minecraft version from a SemVer build key (e.g. {@code +mc26.2} or {@code +26.2}). */
    public static @NotNull Optional<SemanticVersion> extractMcVersionFromBuildKey(@NotNull SemanticVersion version) {
        Optional<String> buildKey = version.getBuildKey();
        if (buildKey.isEmpty()) {
            return Optional.empty();
        }
        String raw = buildKey.get().trim();
        if (raw.regionMatches(true, 0, "mc", 0, 2)) {
            raw = raw.substring(2);
        }
        return parseMinecraftVersion(raw);
    }

    public static @NotNull String stripLeadingV(@NotNull String version) {
        return (version.startsWith("v") || version.startsWith("V"))
                ? version.substring(1)
                : version;
    }

    // ── Internal Helpers ──────────────────────────────────────────────────

    private static @NotNull SemanticVersion toSemanticModVersion(@Nullable Version version) {
        if (version instanceof SemanticVersion semantic) {
            return semantic;
        }
        return version == null
                ? FALLBACK_VERSION
                : parseModVersion(version.getFriendlyString()).orElse(FALLBACK_VERSION);
    }

    private static @NotNull SemanticVersion toSemanticMcVersion(@Nullable Version version) {
        if (version instanceof SemanticVersion semantic) {
            return semantic;
        }
        return version == null
                ? FALLBACK_VERSION
                : parseMinecraftVersion(version.getFriendlyString()).orElse(FALLBACK_VERSION);
    }

    private static @NotNull SemanticVersion parseUnchecked(@NotNull String value) {
        try {
            return SemanticVersion.parse(value);
        } catch (VersionParsingException exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /**
     * Snapshot of the currently running mod installation derived from Fabric's {@link ModContainer} and {@link ModOrigin}.
     */
    public record Installation(
            @NotNull String modId,
            @NotNull SemanticVersion modVersion,
            @NotNull SemanticVersion minecraftVersion,
            @NotNull ModOrigin.Kind originKind,
            @Nullable Path jarPath,
            @Nullable String nonInstallableReason
    ) implements Describable {
        public boolean isInstallable() {
            return jarPath != null;
        }

        @Override
        public @NotNull String describe() {
            String location = jarPath != null
                    ? ErrorReport.sanitizePath(jarPath)
                    : (nonInstallableReason != null ? nonInstallableReason : originKind.name());
            return modId + " " + modVersion.getFriendlyString()
                    + " (mc=" + minecraftVersion.getFriendlyString()
                    + ", origin=" + originKind + ", " + location + ")";
        }

        /** Reads the live Fabric installation defensively so headless test mocks never throw. */
        public static @NotNull Installation current() {
            ModContainer modContainer = BazaarUtils.MOD_CONTAINER;
            SemanticVersion modVersion = toSemanticModVersion(
                    modContainer.getMetadata() != null ? modContainer.getMetadata().getVersion() : null
            );
            SemanticVersion mcVersion = FabricLoader.getInstance()
                    .getModContainer("minecraft")
                    .map(ModContainer::getMetadata)
                    .map(meta -> toSemanticMcVersion(meta.getVersion()))
                    .orElse(FALLBACK_VERSION);

            return fromOrigin(BazaarUtils.MOD_ID, modVersion, mcVersion, modContainer.getOrigin());
        }

        static @NotNull Installation fromOrigin(
                @NotNull String modId,
                @NotNull SemanticVersion modVersion,
                @NotNull SemanticVersion mcVersion,
                @Nullable ModOrigin origin
        ) {
            if (origin == null) {
                return new Installation(modId, modVersion, mcVersion, ModOrigin.Kind.UNKNOWN, null, "Mod origin unavailable");
            }

            ModOrigin.Kind kind = origin.getKind();
            if (kind == null) {
                return new Installation(modId, modVersion, mcVersion, ModOrigin.Kind.UNKNOWN, null, "Unknown Fabric mod origin");
            }

            return switch (kind) {
                case PATH -> {
                    List<Path> paths = origin.getPaths();
                    if (paths == null || paths.size() != 1) {
                        yield new Installation(modId, modVersion, mcVersion, kind, null, "Multiple or empty mod paths");
                    }
                    Path candidate = paths.getFirst().toAbsolutePath().normalize();
                    Path fileName = candidate.getFileName();
                    boolean isJarFile = Files.isRegularFile(candidate)
                            && fileName != null
                            && fileName.toString().toLowerCase(Locale.ROOT).endsWith(".jar");
                    if (isJarFile) {
                        yield new Installation(modId, modVersion, mcVersion, kind, candidate, null);
                    }
                    yield new Installation(modId, modVersion, mcVersion, kind, null, "Running from unpacked/non-JAR path");
                }
                case NESTED -> new Installation(
                        modId,
                        modVersion,
                        mcVersion,
                        kind,
                        null,
                        "Nested inside parent mod '" + origin.getParentModId() + "'"
                );
                case UNKNOWN -> new Installation(modId, modVersion, mcVersion, kind, null, "Unknown Fabric mod origin");
            };
        }
    }
}
