package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import net.minecraft.util.FileUtil;
import net.minecraft.util.StringRepresentable;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Sealed format-aware file IO contract paired with its {@link Format} enumeration and
 * shared atomic NIO primitives (directory creation, atomic move with fallback, UTF-8
 * read/write, and corruption quarantine).
 */
@NullMarked
public sealed interface FileIO permits JsonIO, MarkdownIO, YamlIO {
    Format format();

    default boolean matches(Path path) {
        return format().matches(path);
    }

    default Path resolve(Path directory, String stem) {
        return format().resolve(directory, stem);
    }

    default Optional<String> stripExtension(Path path) {
        return format().stripExtension(path);
    }

    default void writeAtomic(Path path, String content) throws IOException {
        writeStringAtomic(path, content);
    }

    default Optional<String> readString(Path path) {
        return readStringIfPresent(path);
    }

    default void quarantine(Path path) {
        quarantineFile(path);
    }

    /** Creates a debounced {@link AsyncWriter} writing encoded payloads atomically through this {@link FileIO}. */
    default <T> AsyncWriter<T> asyncWriter(
            AsyncWriter.Encoder<T> encoder,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return new AsyncWriter<>(this, encoder, onWriteSuccess, onWriteFailure);
    }

    /** Creates an {@link AsyncWriter} with a custom debounce interval backed by this {@link FileIO}. */
    default <T> AsyncWriter<T> asyncWriter(
            AsyncWriter.Encoder<T> encoder,
            Duration debounce,
            Consumer<Path> onWriteSuccess,
            BiConsumer<Path, Exception> onWriteFailure
    ) {
        return new AsyncWriter<>(this, encoder, debounce, onWriteSuccess, onWriteFailure);
    }

    /** Creates {@code dir} (and missing parents) safely via Minecraft's {@link FileUtil#createDirectoriesSafe(Path)}. */
    static void ensureDirectory(@Nullable Path dir) throws IOException {
        if (dir != null) {
            FileUtil.createDirectoriesSafe(dir);
        }
    }

    /**
     * Moves {@code source} to {@code target} using {@link StandardCopyOption#ATOMIC_MOVE},
     * falling back to a non-atomic move when the filesystem does not support atomic moves.
     */
    static void moveAtomic(Path source, Path target, boolean replaceExisting) throws IOException {
        try {
            if (replaceExisting) {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
            }
        } catch (AtomicMoveNotSupportedException notSupported) {
            if (replaceExisting) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            } else {
                Files.move(source, target);
            }
        }
    }

    /**
     * Atomically writes {@code content} as UTF-8 to {@code path} via a sibling temp file,
     * creating parent directories safely and cleaning up any partial temp file on failure.
     */
    static void writeStringAtomic(Path path, String content) throws IOException {
        ensureDirectory(path.getParent());

        Path tmp = path.resolveSibling(path.getFileName() + "." + Thread.currentThread().threadId() + ".tmp");
        try {
            Files.writeString(tmp, content, StandardCharsets.UTF_8);
            moveAtomic(tmp, path, true);
        } catch (Exception exception) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException deleteFailure) {
                exception.addSuppressed(deleteFailure);
            }

            throw exception;
        }
    }

    /** Reads {@code path} as UTF-8 if it exists as a regular file, returning empty on missing or unreadable files. */
    static Optional<String> readStringIfPresent(Path path) {
        try {
            if (!Files.isRegularFile(path)) {
                return Optional.empty();
            }

            return Optional.of(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException exception) {
            LogHolder.LOG.warn("Failed to read file {}", path, exception);

            return Optional.empty();
        }
    }

    /** Renames an unreadable file aside with a timestamped {@code .corrupt-} suffix using atomic move fallback. */
    static void quarantineFile(Path path) {
        if (!Files.exists(path)) return;

        Path backup = path.resolveSibling(path.getFileName() + ".corrupt-" + System.currentTimeMillis());

        try {
            moveAtomic(path, backup, false);
            LogHolder.LOG.warn("Backed up unreadable data to {}", backup.getFileName());
        } catch (IOException exception) {
            PlayerChat.error(
                    LogHolder.LOG,
                    ErrorSource.of("io/quarantine"),
                    "Failed to back up unreadable data at " + path.getFileName(),
                    exception,
                    ErrorReport.create().field("path", path));
        }
    }

    static long lastModifiedOrZero(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException ignored) {
            return 0L;
        }
    }

    static long fileSizeOrZero(Path path) {
        try {
            return Files.size(path);
        } catch (IOException ignored) {
            return 0L;
        }
    }

    static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException exception) {
            LogHolder.LOG.debug("Failed to delete stored file {}", path, exception);
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────────

    /**
     * Behavioral enumeration of persisted file formats pairing each extension and fence
     * language with its {@link FileIO} peer implementation.
     */
    enum Format implements StringRepresentable {
        JSON("json", "json", JsonIO.INSTANCE),
        MARKDOWN("md", "markdown", MarkdownIO.INSTANCE),
        YAML("yaml", "yaml", YamlIO.INSTANCE);

        private final String extension;
        private final String dotExtension;
        private final String fenceLanguage;
        private final FileIO io;

        Format(
                String extension,
                String fenceLanguage,
                FileIO io
        ) {
            this.extension = extension;
            this.dotExtension = "." + extension;
            this.fenceLanguage = fenceLanguage;
            this.io = io;
        }

        public String extension() {
            return extension;
        }

        public String dotExtension() {
            return dotExtension;
        }

        public String fenceLanguage() {
            return fenceLanguage;
        }

        public FileIO io() {
            return io;
        }

        @Override
        public String getSerializedName() {
            return extension;
        }

        public boolean matches(Path path) {
            Path fileName = path.getFileName();

            return fileName != null && fileName.toString().endsWith(dotExtension);
        }

        public Path resolve(Path directory, String stem) {
            return directory.resolve(stem + dotExtension);
        }

        public Optional<String> stripExtension(Path path) {
            Path fileName = path.getFileName();
            if (fileName == null) return Optional.empty();

            String name = fileName.toString();
            if (!name.endsWith(dotExtension)) return Optional.empty();

            return Optional.of(name.substring(0, name.length() - dotExtension.length()));
        }

        public static Optional<Format> fromPath(Path path) {
            for (Format format : values()) {
                if (format.matches(path)) {
                    return Optional.of(format);
                }
            }

            return Optional.empty();
        }
    }

    final class LogHolder {
        private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FileIO.class);

        private LogHolder() {}
    }
}
