package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("AsyncWriter core staging, coalescing, retry, and deletion")
class AsyncWriterTest {
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Nested
    @DisplayName("Staging and read-through")
    class StagingAndReadThrough {
        @Test
        @DisplayName("supports 0ms readThroughPending, coalesces writes, and drains synchronously")
        void readThroughAndDrain(@TempDir Path dir) throws IOException {
            Path target = dir.resolve("sample.json");
            List<Path> successes = new ArrayList<>();
            List<Exception> failures = new ArrayList<>();

            AsyncWriter<String> writer = new AsyncWriter<>(
                    JsonIO.INSTANCE,
                    Duration.ofSeconds(5),
                    (path, value) -> JsonIO.writeAtomic(path, 1, Codec.STRING, value),
                    successes::add,
                    (path, error) -> failures.add(error)
            );

            assertSame(JsonIO.INSTANCE, writer.io());
            workerExecutor.deferIo(true);
            writer.stage(target, "first-value");
            writer.stage(target, "latest-value");

            assertEquals(Optional.of("latest-value"), writer.readThroughPending(target));
            assertFalse(Files.exists(target));

            workerExecutor.deferIo(false);
            writer.drainSync(Duration.ofSeconds(2));

            assertTrue(failures.isEmpty());
            assertEquals(1, successes.size());
            assertEquals(Optional.empty(), writer.peekPending(target));

            var onDisk = JsonIO.readAndMigrate(target, 1, ignored -> Codec.STRING);
            assertEquals("latest-value", onDisk.value());
        }

        @Test
        @DisplayName("cancelAll discards staged snapshots without writing to disk")
        void cancelAllDiscardsPending(@TempDir Path dir) {
            Path target = dir.resolve("cancelled.txt");
            AsyncWriter<String> writer = new AsyncWriter<>(
                    FileIO.INSTANCE,
                    Duration.ofSeconds(5),
                    (path, value) -> Files.writeString(path, value, StandardCharsets.UTF_8),
                    ignored -> {},
                    (path, error) -> fail(error)
            );

            workerExecutor.deferIo(true);
            writer.stage(target, "ephemeral");
            assertEquals(Optional.of("ephemeral"), writer.peekPending(target));

            writer.cancelAll();
            assertEquals(Optional.empty(), writer.peekPending(target));
            workerExecutor.deferIo(false);
            writer.drainSync(Duration.ofSeconds(2));
            assertFalse(Files.exists(target));
        }
    }

    @Nested
    @DisplayName("Retry retention and deletion")
    class RetryAndDeletion {
        @Test
        @DisplayName("keeps snapshot staged for retry until superseded or succeeded")
        void failedWriteStaysStagedUntilRetrySucceeds(@TempDir Path dir) throws IOException {
            Path target = dir.resolve("retry.json");
            AtomicBoolean shouldFail = new AtomicBoolean(true);
            List<Exception> failures = new ArrayList<>();

            Codec<String> flakyCodec = Codec.STRING.flatComapMap(
                    value -> value,
                    value -> shouldFail.get()
                            ? DataResult.error(() -> "transient failure")
                            : DataResult.success(value)
            );

            AsyncWriter<String> writer = new AsyncWriter<>(
                    JsonIO.INSTANCE,
                    Duration.ofSeconds(5),
                    (path, value) -> JsonIO.writeAtomic(path, 0, flakyCodec, value),
                    ignored -> {},
                    (path, error) -> failures.add(error)
            );

            writer.stage(target, "important");
            writer.flushPath(target);

            assertEquals(1, failures.size());
            assertEquals(Optional.of("important"), writer.peekPending(target));
            assertFalse(Files.exists(target));

            shouldFail.set(false);
            writer.drainSync(Duration.ofSeconds(2));

            assertEquals(Optional.empty(), writer.peekPending(target));
            assertEquals("important", JsonIO.readAndMigrate(target, 0, ignored -> Codec.STRING).value());
        }

        @Test
        @DisplayName("delete clears staged snapshot and removes file on sequential lane")
        void deleteClearsStagedSnapshotAndRemovesDiskFile(@TempDir Path dir) {
            Path target = dir.resolve("deleted.txt");
            AsyncWriter<String> writer = new AsyncWriter<>(
                    FileIO.INSTANCE,
                    Duration.ofSeconds(5),
                    (path, value) -> Files.writeString(path, value, StandardCharsets.UTF_8),
                    ignored -> {},
                    (path, err) -> fail(err)
            );

            writer.stage(target, "ephemeral: true");
            writer.drainSync(Duration.ofSeconds(2));
            assertTrue(Files.exists(target));

            writer.stage(target, "pending: true");
            writer.delete(target);

            assertEquals(Optional.empty(), writer.peekPending(target));
            assertFalse(Files.exists(target));
        }
    }
}
