package com.github.mkram17.bazaarutils.core.lifecycle;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import net.minecraft.client.Minecraft;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;
import tech.thatgravyboat.repolib.api.RepoAPI;
import tech.thatgravyboat.repolib.api.RepoStatus;
import tech.thatgravyboat.skyblockapi.api.events.misc.RepoStatusEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OnRepoReady.Dispatcher")
class OnRepoReadyTest {
    @Test
    void marshalsOntoClientThreadDeduplicatesIsolatesFailuresAndHandlesNonSuccessStatus() {
        try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
             TestEventBusFixture eventBus = new TestEventBusFixture();
             MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
             MockedStatic<RepoAPI> repoApiMock = Mockito.mockStatic(RepoAPI.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
            List<Runnable> queued = new ArrayList<>();
            Minecraft client = Mockito.mock(Minecraft.class);
            Mockito.doAnswer(invocation -> {
                queued.add(invocation.getArgument(0, Runnable.class));
                return null;
            }).when(client).execute(Mockito.any(Runnable.class));
            minecraftMock.when(Minecraft::getInstance).thenReturn(client);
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

            assertEquals(1, queued.size());
            assertFalse(dispatcher.isReady());
            assertFalse(OnRepoReady.isReady());

            queued.getFirst().run();
            assertTrue(dispatcher.isReady());
            assertTrue(OnRepoReady.isReady());
            assertEquals(List.of(RepoStatus.FAILED, RepoStatus.FAILED), observed);
        }
    }

    @Test
    void catchesUpWhenRepoIsAlreadyInitializedWithoutRunningSynchronously() {
        try (FabricRuntimeFixture fabric = new FabricRuntimeFixture();
             TestEventBusFixture eventBus = new TestEventBusFixture();
             MockedStatic<Minecraft> minecraftMock = Mockito.mockStatic(Minecraft.class, Mockito.withSettings().strictness(Strictness.LENIENT));
             MockedStatic<RepoAPI> repoApiMock = Mockito.mockStatic(RepoAPI.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
            AtomicReference<Runnable> queued = new AtomicReference<>();
            Minecraft client = Mockito.mock(Minecraft.class);
            Mockito.doAnswer(invocation -> {
                queued.set(invocation.getArgument(0, Runnable.class));
                return null;
            }).when(client).execute(Mockito.any(Runnable.class));
            minecraftMock.when(Minecraft::getInstance).thenReturn(client);
            repoApiMock.when(RepoAPI::isInitialized).thenReturn(true);

            List<RepoStatus> observed = new ArrayList<>();
            OnRepoReady.Dispatcher dispatcher = new OnRepoReady.Dispatcher(List.of(observed::add));
            dispatcher.onModuleInit();

            assertNotNull(queued.get());
            assertFalse(dispatcher.isReady());
            assertFalse(OnRepoReady.isReady());
            assertTrue(observed.isEmpty());

            queued.get().run();
            assertTrue(dispatcher.isReady());
            assertTrue(OnRepoReady.isReady());
            assertEquals(List.of(RepoStatus.SUCCESS), observed);
        }
    }
}
