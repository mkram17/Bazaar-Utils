package com.github.mkram17.bazaarutils.utils.storage.profile;

import com.github.mkram17.bazaarutils.core.BazaarUtilsWorkerExecutor;
import com.github.mkram17.bazaarutils.core.Generation;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.player.PlayerChatFixture;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.io.JsonIO;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;
import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;

import com.google.common.util.concurrent.UncheckedExecutionException;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("PagedProfileStorage — multi-profile cached storage and retention policies")
class PagedProfileStorageTest {
    private static final Codec<List<String>> LIST_CODEC = Codec.STRING.listOf()
            .xmap(ArrayList::new, List::copyOf);

    private static final Codec<CounterRecord> COUNTER_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("tag").forGetter(CounterRecord::tag),
            Codec.INT.fieldOf("count").forGetter(CounterRecord::count)
    ).apply(instance, CounterRecord::new));

    private static final StoragePolicy LAZY_QUARANTINE = new StoragePolicy(
            new StoragePolicy.RetentionPolicy.Resident(), StoragePolicy.LoadPolicy.LAZY, StoragePolicy.CorruptionPolicy.QUARANTINE);

    private static final StoragePolicy LAZY_FAIL_FAST = new StoragePolicy(
            new StoragePolicy.RetentionPolicy.Resident(), StoragePolicy.LoadPolicy.LAZY, StoragePolicy.CorruptionPolicy.FAIL_FAST);

    @Order(1)
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Order(2)
    @RegisterExtension
    final FabricRuntimeFixture fabricRuntime = FabricRuntimeFixture.extension();

    @Order(3)
    @RegisterExtension
    final PlayerChatFixture playerChat = PlayerChatFixture.extension();

    private final List<Path> pathsToClean = new ArrayList<>();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @AfterEach
    void tearDown() {
        for (Path path : pathsToClean) {
            deleteRecursively(path);
        }

        pathsToClean.clear();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("StoragePolicy and RetentionPolicy contracts")
    class RetentionPolicyValidation {
        @ParameterizedTest(name = "maxEntries={0}")
        @DisplayName("Bounded retention rejects zero and negative capacities")
        @ValueSource(longs = {0L, -1L, -50L})
        void boundedRejectsNonPositiveCapacity(long badMaxEntries) {
            assertThrows(IllegalArgumentException.class, () -> new StoragePolicy.RetentionPolicy.Bounded(badMaxEntries));
        }

        @Test
        @DisplayName("enforces bounded int overflow and FAIL_FAST / QUARANTINE recovery contracts")
        void retentionPolicyAndCorruptionPolicyEnforceContracts(@TempDir Path dir) throws IOException {
            StoragePolicy.RetentionPolicy.Bounded bounded = StoragePolicy.RetentionPolicy.bounded(12L);
            assertEquals(12, bounded.maxEntriesInt());
            assertThrows(IllegalArgumentException.class, () -> StoragePolicy.RetentionPolicy.bounded(Long.MAX_VALUE).maxEntriesInt());

            StoragePolicy policy = StoragePolicy.LAZY_DEFAULT
                    .withRetention(bounded)
                    .withCorruption(StoragePolicy.CorruptionPolicy.FAIL_FAST);
            assertEquals(StoragePolicy.LoadPolicy.LAZY, policy.load());
            assertEquals(StoragePolicy.CorruptionPolicy.FAIL_FAST, policy.corruption());

            Path badFailFast = dir.resolve("bad-ff.json");
            Files.writeString(badFailFast, "{corrupt", StandardCharsets.UTF_8);
            RuntimeException cause = new RuntimeException("parse boom");
            IllegalStateException thrown = assertThrows(
                    IllegalStateException.class,
                    () -> StoragePolicy.CorruptionPolicy.FAIL_FAST.recover(badFailFast, cause, () -> "fallback"));
            assertSame(cause, thrown.getCause());
            assertTrue(Files.exists(badFailFast));

            Path badQuarantine = dir.resolve("bad-q.json");
            Files.writeString(badQuarantine, "{corrupt", StandardCharsets.UTF_8);
            String recovered = StoragePolicy.CorruptionPolicy.QUARANTINE.recover(badQuarantine, cause, () -> "fallback");
            assertEquals("fallback", recovered);
            assertFalse(Files.exists(badQuarantine));
            try (var files = Files.list(dir)) {
                assertTrue(files.anyMatch(file -> file.getFileName().toString().startsWith("bad-q.json.corrupt-")));
            }
        }
    }

    @Nested
    @DisplayName("Cache lookup, dirty tracking, and disk discovery")
    class CacheAndMutationSemantics {
        @Test
        @DisplayName("peek does not load or register unknown identities while get loads defaults")
        void peekDoesNotLoadWhileGetLoadsDefault() {
            String fileName = uniqueFileName("peek_get");
            ProfileIdentity identity = newIdentity("Apple");
            var storage = new PagedProfileStorage<>(0, fileName, ArrayList::new, ignoredVersion -> LIST_CODEC, LAZY_QUARANTINE);

            assertEquals(Optional.empty(), storage.peek(identity));
            assertFalse(storage.knownKeys().contains(identity));

            List<String> loaded = storage.get(identity);
            assertEquals(List.of(), loaded);
            assertEquals(Optional.of(List.of()), storage.peek(identity));
            assertTrue(storage.knownKeys().contains(identity));
        }

        @Test
        @DisplayName("replaceIfChanged marks dirty only when state actually changes")
        void conditionalMutationsOnlyPersistWhenChanged() {
            String fileName = uniqueFileName("conditional_mutations");
            ProfileIdentity unchangedReplaceId = newIdentity("Cherry");
            ProfileIdentity changedReplaceId = newIdentity("Date");

            var recordStorage = new PagedProfileStorage<>(
                    0,
                    fileName + "_rec",
                    () -> new CounterRecord("init", 0),
                    ignoredVersion -> COUNTER_CODEC,
                    LAZY_QUARANTINE);

            assertFalse(recordStorage.replaceIfChanged(unchangedReplaceId, current -> new CounterRecord("init", 0)));
            assertTrue(recordStorage.replaceIfChanged(changedReplaceId, current -> new CounterRecord("next", current.count() + 1)));
            recordStorage.flush();

            assertFalse(Files.exists(storagePath(unchangedReplaceId, fileName + "_rec")));
            assertTrue(Files.exists(storagePath(changedReplaceId, fileName + "_rec")));
            assertEquals(new CounterRecord("next", 1), recordStorage.get(changedReplaceId));
        }

        @Test
        @DisplayName("Discovers persisted identities on startup without eagerly loading under LAZY policy")
        void discoversPersistedIdentitiesAndCombinesWithInMemoryTouches() throws IOException {
            String fileName = uniqueFileName("disk_scan");
            ProfileIdentity persistedId = newIdentity("Persisted");
            ProfileIdentity inMemoryId = newIdentity("InMemory");

            JsonIO.writeAtomic(
                    storagePath(persistedId, fileName),
                    0,
                    COUNTER_CODEC,
                    new CounterRecord("from-disk", 42));

            Path nonUuidDir = DataStorage.DEFAULT_PATH.resolve("not-a-uuid-dir");
            Files.createDirectories(nonUuidDir);
            pathsToClean.add(nonUuidDir);

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("default", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);

            assertTrue(storage.knownKeys().contains(persistedId));
            assertEquals(Optional.empty(), storage.peek(persistedId));

            storage.set(inMemoryId, new CounterRecord("in-memory", 7));
            Map<ProfileIdentity, CounterRecord> all = storage.allKnown();

            assertEquals(new CounterRecord("from-disk", 42), all.get(persistedId));
            assertEquals(new CounterRecord("in-memory", 7), all.get(inMemoryId));
        }

        @Test
        @DisplayName("replace updates and persists unconditionally while EAGER policy warms persisted profiles on construction")
        void replaceAndEagerWarmup() throws IOException {
            String fileName = uniqueFileName("eager_replace");
            ProfileIdentity persistedId = newIdentity("Warm");
            JsonIO.writeAtomic(
                    storagePath(persistedId, fileName),
                    0,
                    COUNTER_CODEC,
                    new CounterRecord("preloaded", 7));

            StoragePolicy eagerPolicy = new StoragePolicy(
                    new StoragePolicy.RetentionPolicy.Resident(), StoragePolicy.LoadPolicy.EAGER, StoragePolicy.CorruptionPolicy.QUARANTINE);
            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("default", 0), ignoredVersion -> COUNTER_CODEC, eagerPolicy);

            assertEquals(Optional.of(new CounterRecord("preloaded", 7)), storage.peek(persistedId));

            CounterRecord replaced = storage.replace(persistedId, cur -> new CounterRecord("updated", cur.count() + 1));
            assertEquals(new CounterRecord("updated", 8), replaced);
            storage.flush();
            assertEquals(new CounterRecord("updated", 8),
                    JsonIO.readAndMigrate(storagePath(persistedId, fileName), 0, ignored -> COUNTER_CODEC).value());
        }

        @Test
        @DisplayName("peekOrPrefetch cleans up in-flight state when executor rejects prefetch")
        void peekOrPrefetchCleansUpOnRejection() throws IOException {
            String fileName = uniqueFileName("prefetch_reject");
            ProfileIdentity persistedId = newIdentity("Prefetch");
            JsonIO.writeAtomic(
                    storagePath(persistedId, fileName),
                    0,
                    COUNTER_CODEC,
                    new CounterRecord("disk", 3));

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("default", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);

            AtomicBoolean reject = new AtomicBoolean(true);
            ExecutorService switchable = Mockito.mock(ExecutorService.class);
            Mockito.doAnswer(inv -> {
                if (reject.get()) throw new RejectedExecutionException("pool closed");
                inv.getArgument(0, Runnable.class).run();

                return null;
            }).when(switchable).execute(Mockito.any(Runnable.class));
            Mockito.when(BazaarUtilsWorkerExecutor.io()).thenReturn(switchable);

            assertThrows(RejectedExecutionException.class, () -> storage.peekOrPrefetch(persistedId));
            assertEquals(Optional.empty(), storage.peek(persistedId));

            // Rejection must have cleaned up the in-flight marker so a subsequent call retries and loads.
            reject.set(false);
            assertEquals(Optional.empty(), storage.peekOrPrefetch(persistedId));
            assertEquals(Optional.of(new CounterRecord("disk", 3)), storage.peek(persistedId));
        }
    }

    @Nested
    @DisplayName("Bounded retention eviction and global flush")
    class BoundedEvictionAndFlushing {
        @Test
        @DisplayName("Bounded retention stages and flushes evicted dirty entry without losing state")
        void boundedRetentionFlushesDirtyEntryOnEviction() {
            String fileName = uniqueFileName("bounded_eviction");
            ProfileIdentity first = newIdentity("First");
            ProfileIdentity second = newIdentity("Second");
            StoragePolicy boundedPolicy = new StoragePolicy(
                    new StoragePolicy.RetentionPolicy.Bounded(1L), StoragePolicy.LoadPolicy.LAZY, StoragePolicy.CorruptionPolicy.QUARANTINE);

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("default", 0), ignoredVersion -> COUNTER_CODEC, boundedPolicy);

            workerExecutor.deferIo(true);
            storage.set(first, new CounterRecord("evicted-value", 99));
            assertFalse(Files.exists(storagePath(first, fileName)));

            storage.set(second, new CounterRecord("resident-value", 1));

            // Evicted dirty entry stays visible through peek() via writer.peekPending while IO is deferred.
            assertEquals(Optional.of(new CounterRecord("evicted-value", 99)), storage.peek(first));
            assertEquals(new CounterRecord("evicted-value", 99), storage.get(first));
            workerExecutor.runIoQueue();
            assertTrue(Files.exists(storagePath(first, fileName)), "Evicted dirty entry must flush to disk");
        }

        @Test
        @DisplayName("peekOrPrefetch returns empty non-blockingly, loads on io(), and advances generation")
        void peekOrPrefetchLoadsAsynchronouslyAndAdvancesGeneration() throws IOException {
            String fileName = uniqueFileName("prefetch");
            ProfileIdentity identity = newIdentity("PrefetchProfile");
            JsonIO.writeAtomic(storagePath(identity, fileName), 0, COUNTER_CODEC, new CounterRecord("prefetched", 77));

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("default", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);

            workerExecutor.deferIo(true);
            Generation gen = storage.generation();
            Object before = gen.capture();

            assertEquals(Optional.empty(), storage.peekOrPrefetch(identity));
            assertEquals(1, workerExecutor.pendingIoCount());
            assertTrue(gen.isCurrent(before));

            // Duplicate call while in flight is single-flight.
            assertEquals(Optional.empty(), storage.peekOrPrefetch(identity));
            assertEquals(1, workerExecutor.pendingIoCount());

            workerExecutor.runIoQueue();
            assertFalse(gen.isCurrent(before));
            assertEquals(Optional.of(new CounterRecord("prefetched", 77)), storage.peekOrPrefetch(identity));
        }

        @Test
        @DisplayName("flushAll persists dirty entries across all live storage instances")
        void flushAllPersistsAcrossInstances() {
            String firstFile = uniqueFileName("flush_all_a");
            String secondFile = uniqueFileName("flush_all_b");
            ProfileIdentity identity = newIdentity("GlobalFlush");

            var firstStorage = new PagedProfileStorage<>(
                    0, firstFile, () -> new CounterRecord("a", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);
            var secondStorage = new PagedProfileStorage<>(
                    0, secondFile, () -> new CounterRecord("b", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);

            firstStorage.set(identity, new CounterRecord("a-saved", 10));
            secondStorage.set(identity, new CounterRecord("b-saved", 20));

            PagedProfileStorage.flushAll();

            assertTrue(Files.exists(storagePath(identity, firstFile)));
            assertTrue(Files.exists(storagePath(identity, secondFile)));
        }
    }

    @Nested
    @DisplayName("Schema migration and corruption handling")
    class MigrationAndCorruptionPolicies {
        @Test
        @DisplayName("Migrates older version on load and re-writes current schema on flush")
        void migratesOlderVersionAndPersistsOnFlush() throws IOException {
            String fileName = uniqueFileName("paged_migration");
            ProfileIdentity identity = newIdentity("Migrated");
            Path path = storagePath(identity, fileName);

            JsonIO.writeAtomic(path, 0, versionedCodec(0), new CounterRecord("v0-tag", 5));

            var storage = new PagedProfileStorage<>(
                    1,
                    fileName,
                    () -> new CounterRecord("default", 0),
                    PagedProfileStorageTest::versionedCodec,
                    LAZY_QUARANTINE);

            assertEquals(new CounterRecord("v0-tag-v1", 5), storage.get(identity));

            storage.flush();
            var reRead = JsonIO.readAndMigrate(path, 1, PagedProfileStorageTest::versionedCodec);
            assertFalse(reRead.migrated());
            assertEquals(new CounterRecord("v0-tag-v1", 5), reRead.value());
        }

        @Test
        @DisplayName("QUARANTINE policy quarantines corrupt file, reports error, and returns default")
        void quarantinePolicyQuarantinesAndReturnsDefault() throws IOException {
            String fileName = uniqueFileName("paged_quarantine");
            ProfileIdentity identity = newIdentity("CorruptQ");
            Path path = storagePath(identity, fileName);
            Files.createDirectories(path.getParent());
            Files.writeString(path, "{{broken", StandardCharsets.UTF_8);

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("fallback", 0), ignoredVersion -> COUNTER_CODEC, LAZY_QUARANTINE);

            assertEquals(new CounterRecord("fallback", 0), storage.get(identity));
            assertFalse(Files.exists(path));

            var error = playerChat.assertError(ErrorSource.of("storage/profile/paged/load"));
            assertEquals("Failed to load " + fileName + " for profile " + identity, error.message());
            assertNotNull(error.cause());
            assertNotNull(error.report());

            try (Stream<Path> siblings = Files.list(path.getParent())) {
                boolean hasQuarantinedFile = siblings
                        .map(sibling -> sibling.getFileName().toString())
                        .anyMatch(name -> name.startsWith(fileName + ".json.corrupt-"));
                assertTrue(hasQuarantinedFile);
            }
        }

        @Test
        @DisplayName("FAIL_FAST policy throws IllegalStateException and preserves corrupt file without quarantine")
        void failFastPolicyThrowsWithoutQuarantining() throws IOException {
            String fileName = uniqueFileName("paged_fail_fast");
            ProfileIdentity identity = newIdentity("CorruptFF");
            Path path = storagePath(identity, fileName);
            Files.createDirectories(path.getParent());
            Files.writeString(path, "{{broken", StandardCharsets.UTF_8);

            var storage = new PagedProfileStorage<>(
                    0, fileName, () -> new CounterRecord("fallback", 0), ignoredVersion -> COUNTER_CODEC, LAZY_FAIL_FAST);

            UncheckedExecutionException thrown = assertThrows(UncheckedExecutionException.class, () -> storage.get(identity));
            assertInstanceOf(IllegalStateException.class, thrown.getCause());
            assertTrue(Files.exists(path), "FAIL_FAST must leave the unreadable file intact on disk");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private ProfileIdentity newIdentity(String profileName) {
        UUID playerUuid = UUID.randomUUID();
        pathsToClean.add(DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()));

        return new ProfileIdentity(playerUuid, profileName);
    }

    private static String uniqueFileName(String prefix) {
        return prefix + "_" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static Path storagePath(ProfileIdentity identity, String fileName) {
        return DataStorage.DEFAULT_PATH
                .resolve(identity.playerUuid().toString())
                .resolve(identity.profileName())
                .resolve(fileName + ".json");
    }

    private static Codec<CounterRecord> versionedCodec(int version) {
        return switch (version) {
            case 0 -> RecordCodecBuilder.create(instance -> instance.group(
                    Codec.STRING.fieldOf("legacyTag").forGetter(CounterRecord::tag),
                    Codec.INT.fieldOf("count").forGetter(CounterRecord::count)
            ).apply(instance, CounterRecord::new));
            case 1 -> RecordCodecBuilder.create(instance -> instance.group(
                    Codec.STRING.fieldOf("tag").forGetter(record ->
                            record.tag().endsWith("-v1") ? record.tag() : record.tag() + "-v1"),
                    Codec.INT.fieldOf("count").forGetter(CounterRecord::count)
            ).apply(instance, CounterRecord::new));
            default -> throw new IllegalArgumentException("Unsupported version: " + version);
        };
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Best-effort cleanup of test directories.
                }
            });
        } catch (IOException ignored) {
            // Best-effort cleanup of test directories.
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private record CounterRecord(String tag, int count) {}
}
