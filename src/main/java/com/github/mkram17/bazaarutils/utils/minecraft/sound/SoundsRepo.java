package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import net.minecraft.client.Minecraft;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Read-only index over available client sounds, backed by {@link SoundManager#getAvailableSounds()}
 * (covering vanilla, modded, and resource-pack {@code sounds.json} definitions plus their localized
 * {@link WeighedSoundEvents#getSubtitle()} labels) with a {@link BuiltInRegistries#SOUND_EVENT}
 * fallback before the client sound manager finishes loading.
 */
public final class SoundsRepo {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SoundsRepo.class);

    private record Snapshot(
            @Nullable SoundManager soundManager,
            int sourceSize,
            @Nullable Identifier sampleId,
            @Nullable WeighedSoundEvents sampleEvents,
            @Nullable Language language,
            boolean fromSoundManager,
            @NotNull List<SoundEntry> entries,
            @NotNull Map<Identifier, SoundEntry> byId
    ) {}

    private static volatile @Nullable Snapshot cachedSnapshot;

    private SoundsRepo() {}

    /**
     * Typed representation of one or more {@code @SoundTag} filter values.
     * Supports path prefixes ({@code "ui"}, {@code "block.note_block"}), namespaces
     * ({@code "bazaarutils:"}), and namespaced prefixes ({@code "minecraft:entity.experience_orb"}).
     */
    public sealed interface SoundFilter
            permits SoundFilter.All,
            SoundFilter.Prefix,
            SoundFilter.Namespace,
            SoundFilter.NamespacedPrefix,
            SoundFilter.AnyOf {

        record All() implements SoundFilter {
            @Override
            public boolean matches(Identifier id) {
                return true;
            }
        }

        record Prefix(@NotNull String pathPrefix) implements SoundFilter {
            @Override
            public boolean matches(Identifier id) {
                return matchesPathPrefix(id.getPath(), pathPrefix);
            }
        }

        record Namespace(@NotNull String namespace) implements SoundFilter {
            @Override
            public boolean matches(Identifier id) {
                return id.getNamespace().equals(namespace);
            }
        }

        record NamespacedPrefix(@NotNull String namespace, @NotNull String pathPrefix) implements SoundFilter {
            @Override
            public boolean matches(Identifier id) {
                return id.getNamespace().equals(namespace) && matchesPathPrefix(id.getPath(), pathPrefix);
            }
        }

        record AnyOf(@NotNull List<SoundFilter> filters) implements SoundFilter {
            @Override
            public boolean matches(Identifier id) {
                for (SoundFilter filter : filters) {
                    if (filter.matches(id)) return true;
                }
                return false;
            }
        }

        boolean matches(@NotNull Identifier id);

        static @NotNull SoundFilter parse(@Nullable String... rawFilters) {
            if (rawFilters == null || rawFilters.length == 0) return new All();

            List<SoundFilter> parsed = new ArrayList<>(rawFilters.length);
            for (String raw : rawFilters) {
                if (raw == null || raw.isBlank()) continue;
                SoundFilter filter = parseSingle(raw.trim().toLowerCase(Locale.ROOT));
                if (filter != null) {
                    parsed.add(filter);
                }
            }

            if (parsed.isEmpty()) return new All();
            if (parsed.size() == 1) return parsed.getFirst();
            return new AnyOf(List.copyOf(parsed));
        }

        private static @Nullable SoundFilter parseSingle(@NotNull String normalized) {
            int colon = normalized.indexOf(':');
            if (colon >= 0) {
                String namespace = normalized.substring(0, colon);
                String path = trimTrailingDot(normalized.substring(colon + 1));

                if (!Identifier.isValidNamespace(namespace)) {
                    LOG.warn("Unparseable @SoundTag namespace '{}', skipping", normalized);
                    return null;
                }
                if (path.isEmpty() || "*".equals(path)) {
                    return new Namespace(namespace);
                }
                if (!Identifier.isValidPath(path)) {
                    LOG.warn("Unparseable @SoundTag path '{}', skipping", normalized);
                    return null;
                }
                return new NamespacedPrefix(namespace, path);
            }

            String path = trimTrailingDot(normalized);
            if (path.isEmpty() || !Identifier.isValidPath(path)) {
                LOG.warn("Unparseable @SoundTag value '{}', skipping", normalized);
                return null;
            }
            return new Prefix(path);
        }

        private static @NotNull String trimTrailingDot(@NotNull String path) {
            int end = path.length();
            while (end > 0 && path.charAt(end - 1) == '.') {
                end--;
            }
            return path.substring(0, end);
        }

        private static boolean matchesPathPrefix(@NotNull String path, @NotNull String prefix) {
            return path.equals(prefix) || path.startsWith(prefix + ".");
        }
    }

    /** All available sounds, sorted by canonical identifier. */
    public static @NotNull List<SoundEntry> getEntries() {
        return snapshot().entries();
    }

    /** Available sounds matching raw {@code @SoundTag} filter strings. */
    public static @NotNull List<SoundEntry> getEntries(@Nullable String... rawFilters) {
        return getEntries(SoundFilter.parse(rawFilters));
    }

    /** Available sounds matching a pre-parsed {@link SoundFilter}. */
    public static @NotNull List<SoundEntry> getEntries(@NotNull SoundFilter filter) {
        if (filter instanceof SoundFilter.All) return getEntries();

        return snapshot().entries().stream()
                .filter(entry -> filter.matches(entry.id()))
                .toList();
    }

    /** Resolves a persisted or user-typed sound ID to its canonical {@link Identifier}, or {@code null} if unknown. */
    public static @Nullable Identifier resolve(@Nullable String rawId) {
        if (rawId == null || rawId.isBlank()) return null;

        Identifier parsed = Identifier.tryParse(rawId.trim());
        if (parsed == null) return null;

        Snapshot current = snapshot();
        if (current.byId().containsKey(parsed)) return parsed;
        if (BuiltInRegistries.SOUND_EVENT.containsKey(parsed)) return parsed;

        return null;
    }

    /**
     * Resolves a non-blank raw sound ID, logging a throttled warning and returning {@code fallback}
     * when the ID does not match any loaded or registered sound.
     */
    public static @NotNull Identifier resolveOrDefault(@NotNull String rawId, @NotNull Identifier fallback) {
        Identifier resolved = resolve(rawId);
        if (resolved != null) return resolved;

        LOG.warnThrottled(
                "sound-unresolved:" + rawId,
                Duration.ofSeconds(30),
                "Unknown sound '{}', falling back to {}",
                rawId,
                fallback
        );
        return fallback;
    }

    /** Looks up the indexed {@link SoundEntry} for a raw sound ID, or {@code null} if unknown. */
    public static @Nullable SoundEntry findEntry(@Nullable String rawId) {
        Identifier resolved = resolve(rawId);
        if (resolved == null) return null;

        return snapshot().byId().get(resolved);
    }

    /** Canonical persisted string for a sound identifier. */
    public static @NotNull String identify(@Nullable Identifier id) {
        return id != null ? id.toString() : "";
    }

    /** Canonical persisted string for a {@link SoundEvent}. */
    public static @NotNull String identify(@Nullable SoundEvent event) {
        return event != null ? event.location().toString() : "";
    }

    private static @Nullable Snapshot snapshot() {
        Minecraft client = Minecraft.getInstance();
        SoundManager soundManager = client != null ? client.getSoundManager() : null;
        Collection<Identifier> available = soundManager != null ? soundManager.getAvailableSounds() : null;
        Language currentLanguage = Language.getInstance();

        Snapshot current = cachedSnapshot;
        if (available != null && !available.isEmpty()) {
            if (current != null
                    && current.fromSoundManager()
                    && current.soundManager() == soundManager
                    && current.sourceSize() == available.size()
                    && current.language() == currentLanguage
                    && (current.sampleId() == null || soundManager.getSoundEvent(current.sampleId()) == current.sampleEvents())) {
                return current;
            }
            Snapshot rebuilt = buildFromSoundManager(soundManager, available, currentLanguage);
            cachedSnapshot = rebuilt;
            return rebuilt;
        }

        if (current != null && !current.fromSoundManager()) {
            return current;
        }

        Snapshot fallback = buildFromRegistry();
        cachedSnapshot = fallback;
        return fallback;
    }

    private static @Nullable Snapshot buildFromSoundManager(@NotNull SoundManager soundManager, @NotNull Collection<Identifier> available, @NotNull Language language) {
        List<SoundEntry> entries = available.stream()
                .filter(id -> !SoundManager.EMPTY_SOUND_LOCATION.equals(id)
                        && !SoundManager.INTENTIONALLY_EMPTY_SOUND_LOCATION.equals(id))
                .sorted(Comparator.comparing(Identifier::toString))
                .map(id -> {
                    WeighedSoundEvents weighed = soundManager.getSoundEvent(id);
                    Component subtitle = weighed != null ? weighed.getSubtitle() : null;
                    return SoundEntry.of(id, subtitle);
                })
                .toList();

        Identifier sampleId = entries.isEmpty() ? null : entries.getFirst().id();
        WeighedSoundEvents sampleEvents = sampleId != null ? soundManager.getSoundEvent(sampleId) : null;
        return new Snapshot(soundManager, available.size(), sampleId, sampleEvents, language, true, entries, indexById(entries));
    }

    private static @NotNull Snapshot buildFromRegistry() {
        List<SoundEntry> entries = BuiltInRegistries.SOUND_EVENT.keySet().stream()
                .sorted(Comparator.comparing(Identifier::toString))
                .map(id -> SoundEntry.of(id, null))
                .toList();

        return new Snapshot(null, entries.size(), null, null, null, false, entries, indexById(entries));
    }

    private static @NotNull Map<Identifier, SoundEntry> indexById(@NotNull List<SoundEntry> entries) {
        Map<Identifier, SoundEntry> map = new LinkedHashMap<>(entries.size());
        for (SoundEntry entry : entries) {
            map.put(entry.id(), entry);
        }
        return Map.copyOf(map);
    }
}
