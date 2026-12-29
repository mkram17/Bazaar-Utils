package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.MinecraftClientFixture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OnRepoReady.Dispatcher")
class OnRepoReadyTest {
    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture fabric = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @Order(3)
    @RegisterExtension
    final MinecraftClientFixture minecraft = MinecraftClientFixture.extension();

    @Test
    void marshalsOntoClientThreadDeduplicatesIsolatesFailuresAndHandlesNonSuccessStatus() {
        minecraft.runTasksImmediately(false);

        try (MockedStatic<RepoAPI> repoApiMock = Mockito.mockStatic(
                RepoAPI.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
            repoApiMock.when(RepoAPI::isInitialized).thenReturn(false);

            List<RepoStatus> observed = new ArrayList<>();
            OnRepoReady.Dispatcher dispatcher = new OnRepoReady.Dispatcher(List.of(
                    status -> {
                        observed.add(status);
                        throw new IllegalStateException("repo hook boom");
                    },
                    observed::add
            ));
            dispatcher.onModuleInit();

            RepoStatusEvent failedEvent = Mockito.mock(RepoStatusEvent.class);
            Mockito.when(failedEvent.getStatus()).thenReturn(RepoStatus.FAILED);
            RepoStatusEvent successEvent = Mockito.mock(RepoStatusEvent.class);
            Mockito.when(successEvent.getStatus()).thenReturn(RepoStatus.SUCCESS);

            // onModuleInit() subscribes on BazaarUtils.EVENT_BUS (bound to TestEventBusFixture's delegating bus).
            BazaarUtils.EVENT_BUS.post(failedEvent, null, null);
            BazaarUtils.EVENT_BUS.post(successEvent, null, null);

            assertEquals(1, minecraft.queuedTasks().size());
            assertFalse(dispatcher.isReady());
            assertFalse(OnRepoReady.isReady());

            minecraft.drainTasks();
            assertTrue(dispatcher.isReady());
            assertTrue(OnRepoReady.isReady());
            assertEquals(List.of(RepoStatus.FAILED, RepoStatus.FAILED), observed);
        }
    }

    @Test
    void catchesUpWhenRepoIsAlreadyInitializedWithoutRunningSynchronously() {
        minecraft.runTasksImmediately(false);

        try (MockedStatic<RepoAPI> repoApiMock = Mockito.mockStatic(
                RepoAPI.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
            repoApiMock.when(RepoAPI::isInitialized).thenReturn(true);

            List<RepoStatus> observed = new ArrayList<>();
            OnRepoReady.Dispatcher dispatcher = new OnRepoReady.Dispatcher(List.of(observed::add));
            dispatcher.onModuleInit();

            assertEquals(1, minecraft.queuedTasks().size());
            assertFalse(dispatcher.isReady());
            assertFalse(OnRepoReady.isReady());
            assertTrue(observed.isEmpty());

            minecraft.drainTasks();
            assertTrue(dispatcher.isReady());
            assertTrue(OnRepoReady.isReady());
            assertEquals(List.of(RepoStatus.SUCCESS), observed);
        }
    }
}
