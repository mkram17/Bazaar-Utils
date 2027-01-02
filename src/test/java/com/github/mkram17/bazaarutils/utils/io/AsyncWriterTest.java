package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@Tag("unit")
@DisplayName("AsyncWriter & FileIO format-specific writers")
class AsyncWriterTest {
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Nested
    @DisplayName("Versioned JSON writer")
    class VersionedJsonWriter {
        @Test
        @DisplayName("supports 0ms readThroughPending and drains versioned JSON")
        void jsonAsyncWriterReadThroughAndDrain(@TempDir Path dir) throws IOException {
            Path target = dir.resolve("sample.json");
            List<Path> successes = new ArrayList<>();
            List<Exception> failures = new ArrayList<>();

            AsyncWriter<String> writer = JsonIO.asyncVersionedWriter(
                    1,
                    Codec.STRING,
                    Duration.ofSeconds(5),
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
    }

    @Nested
    @DisplayName("Retry retention")
    class RetryRetention {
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

            AsyncWriter<String> writer = JsonIO.asyncVersionedWriter(
                    0,
                    flakyCodec,
                    Duration.ofSeconds(5),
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
    }

    @Nested
    @DisplayName("Format writers and deletion")
    class FormatWritersAndDeletion {
        @Test
        @DisplayName("MarkdownIO.asyncFencedWriter writes fenced blocks through FileIO without JSON coupling")
        void markdownAsyncFencedWriterWritesFencedContent(@TempDir Path dir) throws IOException {
            Path target = dir.resolve("dump.md");
            AsyncWriter<String> writer = MarkdownIO.asyncFencedWriter(
                    FileIO.Format.YAML,
                    Duration.ofSeconds(5),
                    ignored -> {},
                    (path, error) -> fail(error)
            );

            assertSame(MarkdownIO.INSTANCE, writer.io());
            writer.stage(target, "key: value");
            writer.drainSync(Duration.ofSeconds(2));

            assertEquals("```yaml\nkey: value\n```", Files.readString(target, StandardCharsets.UTF_8));
        }

        @Test
        @DisplayName("delete clears staged snapshot and removes file on sequential lane")
        void deleteClearsStagedSnapshotAndRemovesDiskFile(@TempDir Path dir) {
            Path target = dir.resolve("deleted.yaml");
            AsyncWriter<String> writer = YamlIO.asyncWriter(ignored -> {}, (path, err) -> fail(err));

            writer.stage(target, "ephemeral: true");
            writer.drainSync(Duration.ofSeconds(2));
            assertTrue(Files.exists(target));

            writer.stage(target, "pending: true");
            writer.delete(target);

            assertEquals(Optional.empty(), writer.peekPending(target));
            assertFalse(Files.exists(target));
        }

        @Test
        @DisplayName("cancel(Path) drops one staged snapshot while cancelAll clears all and cancels debounce")
        void cancelAndCancelAllDiscardPendingSnapshotsAndDebounce(@TempDir Path dir) {
            Path first = dir.resolve("first.yaml");
            Path second = dir.resolve("second.yaml");
            ScheduledFuture<?> scheduled = Mockito.mock(ScheduledFuture.class);
            Mockito.when(workerExecutor.sharedMock().schedule(
                    Mockito.any(Runnable.class), Mockito.anyLong(), Mockito.any(TimeUnit.class)))
                    .thenAnswer(inv -> scheduled);

            AsyncWriter<String> writer = YamlIO.asyncWriter(ignored -> {}, (path, err) -> fail(err));
            writer.stage(first, "a: 1");
            writer.stage(second, "b: 2");

            writer.cancel(first);
            assertEquals(Optional.empty(), writer.peekPending(first));
            assertEquals(Optional.of("b: 2"), writer.peekPending(second));

            writer.cancelAll();
            assertEquals(Optional.empty(), writer.peekPending(second));
            Mockito.verify(scheduled).cancel(false);
        }

        @Test
        @DisplayName("coalesces multiple stage calls into a single debounce schedule that flushes all staged paths")
        void coalescesDebounceAndFlushesAllAsync(@TempDir Path dir) throws IOException {
            Path first = dir.resolve("first.yaml");
            Path second = dir.resolve("second.yaml");
            AtomicReference<Runnable> debounceTask = new AtomicReference<>();
            AtomicInteger scheduleCalls = new AtomicInteger();
            ScheduledFuture<?> scheduled = Mockito.mock(ScheduledFuture.class);
            Mockito.when(workerExecutor.sharedMock().schedule(
                    Mockito.any(Runnable.class), Mockito.anyLong(), Mockito.any(TimeUnit.class)))
                    .thenAnswer(inv -> {
                        scheduleCalls.incrementAndGet();
                        debounceTask.set(inv.getArgument(0, Runnable.class));

                        return scheduled;
                    });

            AsyncWriter<String> writer = YamlIO.asyncWriter(ignored -> {}, (path, err) -> fail(err));
            writer.stage(first, "one: 1");
            writer.stage(second, "two: 2");
            writer.stage(first, "one: 10");

            assertEquals(1, scheduleCalls.get());
            assertFalse(Files.exists(first));
            assertFalse(Files.exists(second));

            debounceTask.get().run();

            assertEquals("one: 10", Files.readString(first, StandardCharsets.UTF_8));
            assertEquals("two: 2", Files.readString(second, StandardCharsets.UTF_8));
            assertEquals(Optional.empty(), writer.peekPending(first));
            assertEquals(Optional.empty(), writer.peekPending(second));
        }

        @Test
        @DisplayName("mid-write supersession preserves newer staged snapshot via CAS removal")
        void midWriteSupersessionPreservesNewerSnapshot(@TempDir Path dir) throws IOException {
            Path target = dir.resolve("cas.yaml");
            AtomicReference<AsyncWriter<String>> writerRef = new AtomicReference<>();
            AtomicBoolean injected = new AtomicBoolean();
            AsyncWriter<String> writer = new AsyncWriter<>(
                    YamlIO.INSTANCE,
                    value -> {
                        if (injected.compareAndSet(false, true)) {
                            writerRef.get().stage(target, "v2");
                        }

                        return Optional.of(value);
                    },
                    Duration.ofSeconds(5),
                    ignored -> {},
                    (path, err) -> fail(err)
            );
            writerRef.set(writer);

            workerExecutor.deferIo(true);
            writer.stage(target, "v1");
            writer.flushPath(target);
            workerExecutor.runIoQueue();

            assertEquals("v1", Files.readString(target, StandardCharsets.UTF_8));
            assertEquals(Optional.of("v2"), writer.peekPending(target));

            workerExecutor.deferIo(false);
            writer.drainSync(Duration.ofSeconds(2));
            assertEquals("v2", Files.readString(target, StandardCharsets.UTF_8));
            assertEquals(Optional.empty(), writer.peekPending(target));
        }

        @Test
        @DisplayName("readThroughPending awaits in-flight write before returning")
        void readThroughPendingAwaitsInFlightWrite(@TempDir Path dir) throws Exception {
            Path target = dir.resolve("inflight.yaml");
            CountDownLatch entered = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            AtomicReference<Executor> asyncLane = new AtomicReference<>(task -> Thread.ofVirtual().start(task));
            Mockito.when(BazaarUtilsWorkerExecutor.newSequentialIo())
                    .thenAnswer(inv -> asyncLane.get());

            AsyncWriter<String> writer = new AsyncWriter<>(
                    YamlIO.INSTANCE,
                    value -> {
                        entered.countDown();
                        try {
                            assertTrue(release.await(2, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            fail(e);
                        }

                        return Optional.of(value);
                    },
                    Duration.ofSeconds(5),
                    ignored -> {},
                    (path, err) -> fail(err)
            );

            writer.stage(target, "inflight-value");
            CompletableFuture<Void> flushFuture = writer.flushPath(target);
            assertTrue(entered.await(2, TimeUnit.SECONDS));

            // Clear staged snapshot while writeFuture is still in flight to force the pendingWrites barrier wait.
            writer.cancel(target);
            AtomicBoolean readerReturned = new AtomicBoolean();
            CompletableFuture<Optional<String>> reader = CompletableFuture.supplyAsync(() -> {
                Optional<String> result = writer.readThroughPending(target);
                readerReturned.set(true);

                return result;
            });
            // Release after brief spin on reader future? No Thread.sleep: check reader is not done immediately,
            // wait on flushFuture after releasing from another check.
            assertFalse(readerReturned.get());
            release.countDown();
            assertEquals(Optional.empty(), reader.get(2, TimeUnit.SECONDS));
            flushFuture.get(2, TimeUnit.SECONDS);
            assertEquals(Optional.empty(), writer.readThroughPending(target));
        }

        @Test
        @DisplayName("reports RejectedExecutionException on flushPath and delete without leaking pendingWrites")
        void handlesRejectedExecutionOnFlushAndDelete(@TempDir Path dir) {
            Path target = dir.resolve("rejected.yaml");
            List<Exception> failures = new ArrayList<>();
            Executor rejecting = task -> {
                throw new RejectedExecutionException("shutdown");
            };
            Mockito.when(BazaarUtilsWorkerExecutor.newSequentialIo())
                    .thenReturn(rejecting);

            AsyncWriter<String> writer = YamlIO.asyncWriter(ignored -> {}, (path, err) -> failures.add(err));
            writer.stage(target, "val");

            CompletableFuture<Void> flush = writer.flushPath(target);
            assertTrue(flush.isDone());
            assertEquals(Optional.of("val"), writer.peekPending(target));
            assertEquals(1, failures.size());
            assertTrue(failures.getFirst() instanceof RejectedExecutionException);

            CompletableFuture<Void> delete = writer.delete(target);
            assertTrue(delete.isDone());
            assertEquals(Optional.empty(), writer.peekPending(target));
            assertEquals(2, failures.size());
            assertTrue(failures.get(1) instanceof RejectedExecutionException);
        }
    }
}
