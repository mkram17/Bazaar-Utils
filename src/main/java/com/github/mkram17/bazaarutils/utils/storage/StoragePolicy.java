package com.github.mkram17.bazaarutils.utils.storage;

import com.github.mkram17.bazaarutils.utils.io.FileIO;
import net.minecraft.util.StringRepresentable;
import org.jetbrains.annotations.NotNull;

import java.nio.file.Path;
import java.util.function.Supplier;

/** How and when a storage engine's data gets persisted, loaded, and recovered from corruption. */
public record StoragePolicy(
        @NotNull RetentionPolicy retention,
        @NotNull LoadPolicy load,
        @NotNull CorruptionPolicy corruption
) {
    /** Resident retention, eager loading, and quarantine-on-corruption. */
    public static final @NotNull StoragePolicy DEFAULT =
            new StoragePolicy(RetentionPolicy.RESIDENT, LoadPolicy.EAGER, CorruptionPolicy.QUARANTINE);

    /** Resident retention, lazy loading, and quarantine-on-corruption. */
    public static final @NotNull StoragePolicy LAZY_DEFAULT =
            new StoragePolicy(RetentionPolicy.RESIDENT, LoadPolicy.LAZY, CorruptionPolicy.QUARANTINE);

    public @NotNull StoragePolicy withRetention(@NotNull RetentionPolicy retention) {
        return new StoragePolicy(retention, load, corruption);
    }

    public @NotNull StoragePolicy withLoad(@NotNull LoadPolicy load) {
        return new StoragePolicy(retention, load, corruption);
    }

    public @NotNull StoragePolicy withCorruption(@NotNull CorruptionPolicy corruption) {
        return new StoragePolicy(retention, load, corruption);
    }

    /** Retention contract specifying whether entries stay resident indefinitely or evict beyond a bound. */
    public sealed interface RetentionPolicy permits RetentionPolicy.Resident, RetentionPolicy.Bounded {
        @NotNull RetentionPolicy RESIDENT = new Resident();

        static @NotNull Bounded bounded(long maxEntries) {
            return new Bounded(maxEntries);
        }

        /** Never evicted once loaded. */
        record Resident() implements RetentionPolicy {}

        /** Evictable once more than {@code maxEntries} entries are resident at once. */
        record Bounded(long maxEntries) implements RetentionPolicy {
            public Bounded {
                if (maxEntries <= 0L) {
                    throw new IllegalArgumentException("Bounded retention maxEntries must be positive: " + maxEntries);
                }
            }

            public int maxEntriesInt() {
                if (maxEntries > Integer.MAX_VALUE) {
                    throw new IllegalArgumentException("Bounded retention maxEntries exceeds int range: " + maxEntries);
                }
                return (int) maxEntries;
            }
        }
    }

    /** Whether known identities are paged in only on first touch, or all warmed in the background at construction. */
    public enum LoadPolicy {
        LAZY,
        EAGER
    }

    /** How a corrupted or unreadable persisted record is handled on load. */
    public enum CorruptionPolicy implements StringRepresentable {
        QUARANTINE("quarantine") {
            @Override
            public <T> @NotNull T recover(
                    @NotNull Path path,
                    @NotNull Throwable cause,
                    @NotNull Supplier<@NotNull T> fallback
            ) {
                FileIO.quarantineFile(path);
                return fallback.get();
            }
        },
        FAIL_FAST("fail_fast") {
            @Override
            public <T> @NotNull T recover(
                    @NotNull Path path,
                    @NotNull Throwable cause,
                    @NotNull Supplier<@NotNull T> fallback
            ) {
                throw new IllegalStateException("Refusing to silently discard unreadable data at " + path, cause);
            }
        };

        private final @NotNull String serializedName;

        CorruptionPolicy(@NotNull String serializedName) {
            this.serializedName = serializedName;
        }

        @Override
        public @NotNull String getSerializedName() {
            return serializedName;
        }

        public abstract <T> @NotNull T recover(
                @NotNull Path path,
                @NotNull Throwable cause,
                @NotNull Supplier<@NotNull T> fallback
        );
    }
}
