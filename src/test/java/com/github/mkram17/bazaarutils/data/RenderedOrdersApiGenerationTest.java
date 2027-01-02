package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.GenerationKeyed;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.data.stored.ProfileSessionFixture;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("RenderedOrdersAPI — GenerationKeyed contract")
class RenderedOrdersApiGenerationTest {
    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final ProfileSessionFixture profileSession = ProfileSessionFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @AfterEach
    void resetRenderedOrders() {
        eventBus.post(new ProfileChangeEvent("cleanup"));
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Frozen page transitions")
    class FrozenPageTransitions {
        @Test
        @DisplayName("bumps on update and matching projectRemoval, and stays unchanged on miss or wrong profile")
        void bumpsOnlyOnActualFrozenMutations() {
            ProfileKey active = profileSession.requireActiveProfile();
            ProfileKey other = RequestFixtures.profile("OtherProfile");
            Order first = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order second = OrderFixtures.sellOrder("COAL", 5.0, 32, 2_000L);

            var state = new RenderedOrdersAPI.State();
            GenerationKeyed.Token initial = state.generation();
            assertSame(initial, state.getGeneration());

            state.update(Map.of(10, first, 11, second), List.of(first, second), active, List.of(), List.of(), "scr-1", "Bazaar Orders");
            GenerationKeyed.Token afterFirstUpdate = state.generation();
            assertNotSame(initial, afterFirstUpdate);
            assertSame(afterFirstUpdate, state.getGeneration());
            assertTrue(afterFirstUpdate.id() > initial.id());

            // Non-matching orderId and wrong profile must NOT bump generation.
            state.projectRemoval(active, UUID.randomUUID());
            assertSame(afterFirstUpdate, state.generation());
            state.projectRemoval(other, first.id());
            assertSame(afterFirstUpdate, state.generation());

            // Matching removal bumps generation and removes the order.
            state.projectRemoval(active, first.id());
            GenerationKeyed.Token afterRemoval = state.generation();
            assertNotSame(afterFirstUpdate, afterRemoval);
            assertEquals(1, state.orders().size());
            assertEquals(second.id(), state.orders().getFirst().id());

            // Second update bumps again.
            state.update(Map.of(11, second), List.of(second), active, List.of(), List.of(), "scr-2", "Bazaar Orders");
            assertNotSame(afterRemoval, state.generation());
            assertNull(state.get(10));
            assertEquals(second.id(), state.get(11).id());
        }

        @Test
        @DisplayName("ignores non-terminal UserOrderEvent.Claimed while keeping frozen slot intact")
        void ignoresNonTerminalOrderClaimedEvent() {
            ProfileKey active = profileSession.requireActiveProfile();
            Order partialOrder = OrderFixtures.withFill(
                    OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L),
                    OrderProgress.exact(32, 16).filled(),
                    new OrderStatus.Partial(1_000L, 2_000L));
            eventBus.register(new RenderedOrdersAPI());

            RenderedOrdersAPI.update(Map.of(10, partialOrder), List.of(partialOrder), active, List.of(), List.of(), "scr-1", "Bazaar Orders");
            GenerationKeyed.Token before = RenderedOrdersAPI.generation();

            eventBus.post(new UserOrderEvent.Claimed(partialOrder, 16, active));

            assertSame(before, RenderedOrdersAPI.generation());
            assertEquals(partialOrder.id(), RenderedOrdersAPI.get(10).id());
        }
    }

    @Nested
    @DisplayName("Live-view fallback and clear transitions")
    class LiveViewAndClearTransitions {
        @Test
        @DisplayName("reuses live-view token while storage is unchanged and bumps when storage mutates or clears")
        void cachesLiveViewTokenAndInvalidatesOnStorageMutationOrClear() {
            ProfileKey active = profileSession.requireActiveProfile();
            Order order = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);

            var state = new RenderedOrdersAPI.State();
            GenerationKeyed.Token live1 = state.generation();
            assertSame(live1, state.generation());

            orderStore.seed(active, order);
            GenerationKeyed.Token live2 = state.generation();
            assertNotSame(live1, live2);
            assertSame(live2, state.generation());

            state.update(Map.of(19, order), List.of(order), active, List.of(), List.of(), "scr-1", "Bazaar Orders");
            GenerationKeyed.Token frozen = state.generation();
            assertNotSame(live2, frozen);

            // Leaving frozen page returns to the cached live-view token.
            state.clearFrozen();
            assertSame(live2, state.generation());

            // clearAll drops the cached live-view so the next lookup computes a fresh token.
            state.clearAll();
            GenerationKeyed.Token live3 = state.generation();
            assertNotSame(live2, live3);
            assertSame(live3, state.generation());
        }

        @Test
        @DisplayName("returns stable EMPTY_GENERATION when no active profile is present")
        void returnsEmptyGenerationWithoutActiveProfile() {
            profileSession.setActiveProfile(null);
            var state = new RenderedOrdersAPI.State();

            GenerationKeyed.Token first = state.generation();
            GenerationKeyed.Token second = state.generation();
            assertSame(first, second);
            assertEquals(0L, first.id());
        }
    }
}
