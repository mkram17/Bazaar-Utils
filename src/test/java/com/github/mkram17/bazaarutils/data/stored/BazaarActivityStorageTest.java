package com.github.mkram17.bazaarutils.data.stored;

import com.github.mkram17.bazaarutils.data.bazaar.activity.BazaarActivityRecord;
import com.github.mkram17.bazaarutils.events.bazaar.activity.BazaarActivityPrunedEvent;
import com.github.mkram17.bazaarutils.features.debug.DebugDumps;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.assertions.DebugDumpAssertions;
import com.github.mkram17.bazaarutils.testsupport.config.BazaarUtilsConfigFixture;
import com.github.mkram17.bazaarutils.testsupport.core.DirectWorkerExecutorFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.activity.ActivityFixtures;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import com.github.mkram17.bazaarutils.utils.debug.DebugDocument;
import com.github.mkram17.bazaarutils.utils.storage.DataStorage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("BazaarActivityStorage — retention filtering, async prefetch, pruning, and dump")
class BazaarActivityStorageTest {
    private static final long DAY_MS = Duration.ofDays(1).toMillis();

    @Order(1)
    @RegisterExtension
    final DirectWorkerExecutorFixture workerExecutor = DirectWorkerExecutorFixture.extension();

    @Order(2)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(3)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(5)
    @RegisterExtension
    final BazaarUtilsConfigFixture config = BazaarUtilsConfigFixture.extension();

    private UUID playerUuid;
    private ProfileKey profile;
    private MockedStatic<ProfileKey> profileKeyMock;

    @BeforeEach
    void setUp() {
        playerUuid = UUID.randomUUID();
        profile = new ProfileKey(playerUuid, "ActivityStorageTest");
        config.setActivityRetentionDays(2);
        profileKeyMock = Mockito.mockStatic(
                ProfileKey.class,
                Mockito.withSettings().defaultAnswer(Mockito.CALLS_REAL_METHODS).strictness(Strictness.LENIENT));
        profileKeyMock.when(ProfileKey::current).thenReturn(Optional.of(profile));
        eventBus.register(new BazaarActivityStorage.ProfilePrefetchListener());
    }

    @AfterEach
    void tearDown() {
        if (profileKeyMock != null) {
            profileKeyMock.close();
        }

        deleteRecursively(DataStorage.DEFAULT_PATH.resolve(playerUuid.toString()));
    }

    @Test
    @DisplayName("pure reads filter expired records without emitting prune events; apply/prune/clear emit prune events")
    void pureReadsFilterAndMutationsEmitPrunedEvents() {
        long nowMs = Instant.now().toEpochMilli();
        BazaarActivityRecord fresh = ActivityFixtures.instantBuy("DIAMOND", 100.0, 10, nowMs);
        BazaarActivityRecord stale = ActivityFixtures.instantBuy("COAL", 50.0, 5, nowMs - 5L * DAY_MS);

        // Expand retention temporarily to persist both records.
        config.setActivityRetentionDays(10);
        BazaarActivityStorage.apply(profile, BazaarActivityStorage.ActivityOp.append(fresh)
                .then(BazaarActivityStorage.ActivityOp.append(stale)));
        assertEquals(2, BazaarActivityStorage.all(profile).size());

        // Tightening retention filters on read without emitting BazaarActivityPrunedEvent.
        config.setActivityRetentionDays(2);
        assertEquals(List.of(fresh), BazaarActivityStorage.all(profile));
        assertTrue(BazaarActivityStorage.find(profile, stale.id()).isEmpty());
        assertTrue(BazaarActivityStorage.find(profile, fresh.id()).isPresent());
        assertTrue(eventBus.emittedEvents(BazaarActivityPrunedEvent.class).isEmpty());

        // Explicit prune removes stale record and emits BazaarActivityPrunedEvent.
        assertEquals(1, BazaarActivityStorage.pruneByRetention(profile));
        List<BazaarActivityPrunedEvent> pruned = eventBus.emittedEvents(BazaarActivityPrunedEvent.class);
        assertEquals(1, pruned.size());
        assertEquals(List.of(stale.id()), pruned.getFirst().getPrunedRecords().stream().map(BazaarActivityRecord::id).toList());

        // Clear removes remaining fresh record and emits another prune event.
        assertEquals(1, BazaarActivityStorage.clear(profile));
        assertTrue(BazaarActivityStorage.all(profile).isEmpty());
        assertEquals(2, eventBus.emittedEvents(BazaarActivityPrunedEvent.class).size());
    }

    @Test
    @DisplayName("ProfilePrefetchListener prefetches and prunes expired records on ProfileChangeEvent")
    void profilePrefetchListenerLoadsAndPrunesOnProfileChange() {
        long nowMs = Instant.now().toEpochMilli();
        BazaarActivityRecord stale = ActivityFixtures.instantBuy("COAL", 50.0, 5, nowMs - 5L * DAY_MS);
        config.setActivityRetentionDays(10);
        BazaarActivityStorage.apply(profile, BazaarActivityStorage.ActivityOp.append(stale));

        config.setActivityRetentionDays(2);
        workerExecutor.deferIo(true);
        minecraft.runTasksImmediately(false);

        eventBus.post(new ProfileChangeEvent(profile.profileName()));
        workerExecutor.runIoQueue();
        minecraft.drainTasks();

        List<BazaarActivityPrunedEvent> pruned = eventBus.emittedEvents(BazaarActivityPrunedEvent.class);
        assertEquals(1, pruned.size());
        assertEquals(List.of(stale.id()), pruned.getFirst().getPrunedRecords().stream().map(BazaarActivityRecord::id).toList());
    }

    @Test
    @DisplayName("renders BazaarActivityStorage.DUMP with profile, retention, and record summary")
    void rendersActivityDump() {
        long nowMs = Instant.now().toEpochMilli();
        BazaarActivityStorage.apply(profile,
                BazaarActivityStorage.ActivityOp.append(ActivityFixtures.instantBuy("DIAMOND", 1_000.0, 10, nowMs)));

        DebugDumps dumps = new DebugDumps(List.of(BazaarActivityStorage.DUMP));
        DebugDocument doc = dumps.build(BazaarActivityStorage.DUMP);

        DebugDumpAssertions.assertLabeledDumpContains(
                "activity",
                doc.toPlainBody(),
                "Active Profile: ActivityStorageTest",
                "Total Records: 1",
                "instant_buy=1");
    }

    private static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }
}
