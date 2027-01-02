package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Generation;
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
@DisplayName("RenderedOrdersAPI — pull-only Generation contract")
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
        @DisplayName("advances generation on update and matching projectRemoval, and stays current on miss or wrong profile")
        void advancesOnlyOnActualFrozenMutations() {
            ProfileKey active = profileSession.requireActiveProfile();
            ProfileKey other = RequestFixtures.profile("OtherProfile");
            Order first = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order second = OrderFixtures.sellOrder("COAL", 5.0, 32, 2_000L);

            var state = new RenderedOrdersAPI.State();
            Generation gen = state.generation();
            Object initial = gen.capture();

            state.update(Map.of(10, first, 11, second), List.of(first, second), active, List.of(), List.of(), "scr-1", "Bazaar Orders");
            assertFalse(gen.isCurrent(initial));
            Object afterFirstUpdate = gen.capture();

            // Non-matching orderId and wrong profile must NOT advance generation.
            state.projectRemoval(active, UUID.randomUUID());
            assertTrue(gen.isCurrent(afterFirstUpdate));
            state.projectRemoval(other, first.id());
            assertTrue(gen.isCurrent(afterFirstUpdate));

            // Matching removal advances generation and removes the order.
            state.projectRemoval(active, first.id());
            assertFalse(gen.isCurrent(afterFirstUpdate));
            assertEquals(1, state.orders().size());
            assertEquals(second.id(), state.orders().getFirst().id());
            Object afterRemoval = gen.capture();

            // Second update advances generation again.
            state.update(Map.of(11, second), List.of(second), active, List.of(), List.of(), "scr-2", "Bazaar Orders");
            assertFalse(gen.isCurrent(afterRemoval));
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
            Generation gen = RenderedOrdersAPI.generation();
            Object before = gen.capture();

            eventBus.post(new UserOrderEvent.Claimed(partialOrder, 16, active));

            assertTrue(gen.isCurrent(before));
            assertEquals(partialOrder.id(), RenderedOrdersAPI.get(10).id());
        }
    }

    @Nested
    @DisplayName("Live-view fallback and clear transitions")
    class LiveViewAndClearTransitions {
        @Test
        @DisplayName("advances live generation when storage mutates or clears, and isolates frozen generation from background writes")
        void liveViewAndFrozenIsolation() {
            ProfileKey active = profileSession.requireActiveProfile();
            Order first = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order second = OrderFixtures.sellOrder("COAL", 5.0, 32, 2_000L);

            var state = new RenderedOrdersAPI.State();
            Generation gen = state.generation();
            Object closedInitial = gen.capture();

            // Background storage write advances generation while closed.
            orderStore.seed(active, first);
            assertFalse(gen.isCurrent(closedInitial));
            assertEquals(1, state.orders().size());
            Object closedAfterSeed = gen.capture();

            // Freezing advances generation.
            state.update(Map.of(10, first), List.of(first), active, List.of(), List.of(), "scr-1", "Bazaar Orders");
            assertFalse(gen.isCurrent(closedAfterSeed));
            Object frozenStamp = gen.capture();

            // Background storage mutation while frozen must NOT invalidate frozen stamp.
            orderStore.seed(active, second);
            assertTrue(gen.isCurrent(frozenStamp));
            assertEquals(first.id(), state.orders().getFirst().id());

            // Leaving frozen page invalidates frozen stamp and reveals live storage order.
            state.clearFrozen();
            assertFalse(gen.isCurrent(frozenStamp));
            assertEquals(second.id(), state.orders().getFirst().id());
            Object closedAfterLeave = gen.capture();

            // clearAll advances frozen generation cleanly.
            state.clearAll();
            assertFalse(gen.isCurrent(closedAfterLeave));
            Object afterClearAll = gen.capture();

            orderStore.clear();
            assertFalse(gen.isCurrent(afterClearAll));
        }

        @Test
        @DisplayName("returns empty view when no active profile is present")
        void returnsEmptyWithoutActiveProfile() {
            profileSession.setActiveProfile(null);
            var state = new RenderedOrdersAPI.State();

            assertTrue(state.bySlot().isEmpty());
            assertTrue(state.orders().isEmpty());
            assertNull(state.get(10));
        }

        @Test
        @DisplayName("advances generation when switching active profile and stays stable while unchanged")
        void advancesGenerationOnProfileSwitch() {
            ProfileKey firstProfile = profileSession.requireActiveProfile();
            ProfileKey secondProfile = RequestFixtures.profile("SecondProfile");
            Order firstOrder = OrderFixtures.buyOrder("MITHRIL", 10.0, 64, 1_000L);
            Order secondOrder = OrderFixtures.sellOrder("COAL", 5.0, 32, 2_000L);
            orderStore.seed(firstProfile, firstOrder);
            orderStore.seed(secondProfile, secondOrder);

            var state = new RenderedOrdersAPI.State();
            Generation gen = state.generation();
            Object stamp1 = gen.capture();
            assertEquals(firstOrder.id(), state.orders().getFirst().id());
            assertTrue(gen.isCurrent(stamp1));

            profileSession.setActiveProfile(secondProfile);
            assertFalse(gen.isCurrent(stamp1));
            Object stamp2 = gen.capture();
            assertEquals(secondOrder.id(), state.orders().getFirst().id());
            assertTrue(gen.isCurrent(stamp2));

            profileSession.setActiveProfile(null);
            assertFalse(gen.isCurrent(stamp2));
            Object nullStamp = gen.capture();
            assertTrue(state.orders().isEmpty());
            assertTrue(gen.isCurrent(nullStamp));
        }
    }
}
