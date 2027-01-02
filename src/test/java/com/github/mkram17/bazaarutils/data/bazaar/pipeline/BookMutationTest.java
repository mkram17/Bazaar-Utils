package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataRegistry;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;

import com.google.common.collect.ImmutableSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("BookMutation")
class BookMutationTest {

    @Nested
    @DisplayName("Chain flattening and factory collapse")
    class ChainFlatteningAndCollapse {
        @ParameterizedTest(name = "{0}")
        @MethodSource("com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutationTest#factoryCollapseCases")
        @DisplayName("collapses no-op factory inputs to None")
        void factoryCollapseMatchesDomainContract(CollapseCase testCase) {
            assertEquals(testCase.expectsNone(), testCase.mutation() instanceof BookMutation.None);
        }

        @Test
        @DisplayName("then() and all() elide None and flatten nested compounds in one pass")
        void thenAndAllElideNoneAndFlattenCompoundInSinglePass() {
            var m1 = BookMutation.<BazaarDataOrigin.OrderPlaced>place(PriceType.INSTASELL, 10.0, 100);
            var m2 = BookMutation.<BazaarDataOrigin.OrderPlaced>place(PriceType.INSTASELL, 11.0, 200);
            var m3 = BookMutation.<BazaarDataOrigin.OrderPlaced>walkUpTo(PriceType.INSTABUY, 50L, 12.0);
            var none = BookMutation.<BazaarDataOrigin.OrderPlaced>none();

            assertSame(m1, m1.then(none));
            assertSame(m1, none.then(m1));
            assertSame(none, BookMutation.all(List.of(none, none)));
            assertSame(m1, BookMutation.all(List.of(none, m1, none)));

            var nested = m1.then(m2).then(none).then(m3);
            var compound = assertInstanceOf(BookMutation.Compound.class, nested);
            assertEquals(List.of(m1, m2, m3), compound.mutations());

            var flattened = BookMutation.all(List.of(none, m1.then(m2), none, m3));
            var flatCompound = assertInstanceOf(BookMutation.Compound.class, flattened);
            assertEquals(List.of(m1, m2, m3), flatCompound.mutations());
        }
    }

    @Nested
    @DisplayName("Reconcile outcomes and fallback")
    class ReconcileOutcomesAndFallback {
        @RegisterExtension
        final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

        @Test
        @DisplayName("ResidualBounds rejects inverted intervals")
        void residualBoundsRejectsInvertedInterval() {
            assertThrows(IllegalArgumentException.class, () -> new BookMutation.Reconcile.ResidualBounds(10L, 5L));
        }

        @ParameterizedTest(name = "residual={0} -> contains={1}")
        @CsvSource(delimiter = '|', value = {
                "-300 | true",
                "250  | true",
                "-301 | false",
                "251  | false"
        })
        @DisplayName("ResidualBounds widens by target slack")
        void residualBoundsWidensByTargetSlack(long residual, boolean expected) {
            var bounds = new BookMutation.Reconcile.ResidualBounds(-100L, 50L);
            // Target with [800, 1000, 1200] -> lowerSlack=200, upperSlack=200 -> effective [-300, 250]
            var target = PriceLevel.Occupancy.of(800L, 1_000L, 1_200L, 1);
            assertEquals(expected, bounds.contains(residual, target));
        }

        @Test
        @DisplayName("Reconcile.resolve() guards absence, external orders, and residual bounds")
        void reconcileResolvePolicyGuardsAbsenceExternalOrdersAndBounds() {
            var target = PriceLevel.Occupancy.of(8_501L, 8_553L, 8_650L, 1);
            var bounds = new BookMutation.Reconcile.ResidualBounds(-47L, 52L);
            var reconcile = new BookMutation.Reconcile<>(
                    PriceType.INSTASELL,
                    100.0,
                    -8_600L,
                    -1,
                    target,
                    bounds,
                    BookMutation.<BazaarDataOrigin.OrderCancelled>none(),
                    ImmutableSet.of());

            var origin = new BazaarDataOrigin.ApiSnapshot(1_000L);
            assertNull(reconcile.resolve(null));
            assertNull(reconcile.resolve(new PriceLevel<>(100.0, 0L, 0, origin)));
            // External order present (seed count 3 - 1 = 2 > target count 1)
            assertNull(reconcile.resolve(new PriceLevel<>(100.0, 20_000L, 3, origin)));
            // Residual out of widened bounds (16_000 - 8_600 = 7_400; residual = -1_153)
            assertNull(reconcile.resolve(new PriceLevel<>(100.0, 16_000L, 2, origin)));
            // Within bounds and clamped to minVolume 8_501
            assertEquals(
                    PriceLevel.Occupancy.of(8_501L, 1),
                    reconcile.resolve(new PriceLevel<>(100.0, 17_063L, 2, origin)));

            // Vacating reconcile (empty target)
            var vacating = new BookMutation.Reconcile<>(
                    PriceType.INSTASELL,
                    100.0,
                    -8_600L,
                    -1,
                    PriceLevel.Occupancy.EMPTY,
                    new BookMutation.Reconcile.ResidualBounds(-47L, 52L),
                    BookMutation.<BazaarDataOrigin.OrderCancelled>none(),
                    ImmutableSet.of());
            assertEquals(PriceLevel.Occupancy.EMPTY, vacating.resolve(new PriceLevel<>(100.0, 8_620L, 1, origin)));
        }

        @Test
        @DisplayName("Reconcile.apply() handles changed, unchanged, declined, and unregistered products")
        void reconcileApplyHandlesChangedUnchangedDeclinedAndUnregistered() {
            UUID orderId = UUID.randomUUID();
            var attributed = ImmutableSet.of(orderId);
            var fallbackId = UUID.randomUUID();
            var fallback = BookMutation.<BazaarDataOrigin.OrderClaimed>filled(fallbackId, PriceType.INSTASELL, 100.0, 50, false);

            var recChanged = new BookMutation.Reconcile<>(
                    PriceType.INSTASELL,
                    100.0,
                    0L,
                    0,
                    PriceLevel.Occupancy.of(8_553L, 1),
                    new BookMutation.Reconcile.ResidualBounds(-47L, 52L),
                    fallback,
                    attributed);

            // 1. Unregistered product -> returns unregistered outcome
            var unregOutcome = recChanged.apply("REC_UNREG", new BazaarDataOrigin.OrderClaimed(2_000L));
            assertNull(unregOutcome.book());
            assertFalse(unregOutcome.changed());

            // 2. CHANGED -> sets changed=true, bumps generation, and preserves Reconcile's attributed fills
            BookFixtures.product("REC_CHANGED").apiAt(1_000L).bid(100.0, 8_580L, 1).seed();
            Object beforeChanged = BazaarDataRegistry.generation().capture();
            var changedOutcome = recChanged.apply("REC_CHANGED", new BazaarDataOrigin.OrderClaimed(2_000L));
            assertTrue(changedOutcome.changed());
            assertFalse(BazaarDataRegistry.generation().isCurrent(beforeChanged));
            assertEquals(8_553L, changedOutcome.book().side(PriceType.INSTASELL).at(100.0).orElseThrow().totalVolume());
            assertTrue(changedOutcome.attributedAt(new PriceGroup(PriceType.INSTASELL, 100.0)).contains(orderId));

            // 3. UNCHANGED -> sets changed=false, does not bump generation, and still preserves attributedOrders
            BookFixtures.product("REC_UNCHANGED").apiAt(1_000L).bid(100.0, 8_553L, 1).seed();
            Object beforeUnchanged = BazaarDataRegistry.generation().capture();
            var unchangedOutcome = recChanged.apply("REC_UNCHANGED", new BazaarDataOrigin.OrderClaimed(2_000L));
            assertFalse(unchangedOutcome.changed());
            assertTrue(BazaarDataRegistry.generation().isCurrent(beforeUnchanged));
            assertTrue(unchangedOutcome.attributedAt(new PriceGroup(PriceType.INSTASELL, 100.0)).contains(orderId));

            // 4. DECLINED -> executes fallback chain unchanged (uses fallback's attributed fill)
            BookFixtures.product("REC_DECLINED").apiAt(1_000L).bid(100.0, 20_000L, 2).seed();
            var declinedOutcome = recChanged.apply("REC_DECLINED", new BazaarDataOrigin.OrderClaimed(2_000L));
            assertTrue(declinedOutcome.changed());
            assertEquals(19_950L, declinedOutcome.book().side(PriceType.INSTASELL).at(100.0).orElseThrow().totalVolume());
            assertTrue(declinedOutcome.attributedAt(new PriceGroup(PriceType.INSTASELL, 100.0)).contains(fallbackId));
            assertFalse(declinedOutcome.attributedAt(new PriceGroup(PriceType.INSTASELL, 100.0)).contains(orderId));
        }
    }

    @Nested
    @DisplayName("Observation and attribution")
    class ObservationAndAttribution {
        @RegisterExtension
        final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

        @Test
        @DisplayName("empty exhaustive splice does not collapse and evicts existing levels")
        void emptyExhaustiveSpliceDoesNotCollapseAndEvictsExistingBook() {
            String productId = "SPLICE_EMPTY";
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(1_000L);
            BookFixtures.product(productId).origin(apiOrigin).ask(20.0, 400L, 2).seed();

            var splice = BookMutation.splice(PriceType.INSTABUY, List.<PriceLevel<BazaarDataOrigin.ApiSnapshot>>of());
            assertInstanceOf(BookMutation.Splice.class, splice);

            var outcome = splice.apply(productId, new BazaarDataOrigin.ApiSnapshot(2_000L));
            assertTrue(outcome.changed());
            assertTrue(outcome.hasEvictions());
            assertTrue(outcome.covers(PriceType.INSTABUY, 20.0));
            assertInstanceOf(BookMutation.MutationOutcome.LevelObservation.ProvenAbsent.class, outcome.observe(PriceType.INSTABUY, 20.0));
            assertTrue(outcome.book().side(PriceType.INSTABUY).isEmpty());
        }

        @Test
        @DisplayName("floor creates unregistered product and raises occupancy without lowering")
        void floorCreatesUnregisteredProductAndRaisesOccupancyWithoutLowering() {
            String productId = "FLOOR";
            var origin1 = new BazaarDataOrigin.OrdersScreen(1_000L, "s1");

            var floor1 = BookMutation.<BazaarDataOrigin.OrdersScreen>floor(
                    PriceType.INSTASELL,
                    Map.of(50.0, PriceLevel.Occupancy.of(300L, 1)));
            Object beforeFloorCreate = BazaarDataRegistry.generation().capture();
            var outcome1 = floor1.apply(productId, origin1);

            assertTrue(outcome1.changed());
            assertFalse(BazaarDataRegistry.generation().isCurrent(beforeFloorCreate));
            assertNotNull(BazaarDataRegistry.get(productId));
            var level1 = outcome1.book().side(PriceType.INSTASELL).at(50.0).orElseThrow();
            assertEquals(300L, level1.totalVolume());
            assertEquals(1, level1.orderCount());

            var lowerFloor = BookMutation.<BazaarDataOrigin.OrdersScreen>floor(
                    PriceType.INSTASELL,
                    Map.of(50.0, PriceLevel.Occupancy.of(100L, 1)));
            Object beforeNoopFloor = BazaarDataRegistry.generation().capture();
            var outcome2 = lowerFloor.apply(productId, new BazaarDataOrigin.OrdersScreen(2_000L, "s2"));
            assertFalse(outcome2.changed());
            assertTrue(BazaarDataRegistry.generation().isCurrent(beforeNoopFloor));
            assertEquals(300L, outcome2.book().side(PriceType.INSTASELL).at(50.0).orElseThrow().totalVolume());
        }

        @Test
        @DisplayName("MutationOutcome records observe fold, walk coverage, and fill attribution")
        void mutationOutcomeObserveFoldAttributionAndWalkCoverageContracts() {
            String productId = "OUTCOME";
            BookFixtures.product(productId).apiAt(1_000L).bid(100.0, 500L, 1).bid(95.0, 300L, 1).seed();

            UUID filledId = UUID.randomUUID();
            var fillDec = BookMutation.<BazaarDataOrigin.OrderFilled>filled(filledId, PriceType.INSTASELL, 95.0, 300, true);
            var withdrawDec = BookMutation.<BazaarDataOrigin.OrderFilled>withdrawn(PriceType.INSTASELL, 95.0, 50);
            var evictAhead = BookMutation.<BazaarDataOrigin.OrderFilled>evictAhead(PriceType.INSTASELL, 95.0);
            var boundedWalk = BookMutation.<BazaarDataOrigin.OrderFilled>walk(PriceType.INSTASELL, 10L);

            // Bounded walk emits NO eviction coverage
            var boundedOutcome = boundedWalk.apply(productId, new BazaarDataOrigin.OrderFilled(1_500L));
            assertFalse(boundedOutcome.hasEvictions());

            // Unbounded evictAhead emits AheadOf coverage + fillDec attributes to filledId while withdrawDec does not
            var combined = fillDec.then(withdrawDec).then(evictAhead);
            var outcome = combined.apply(productId, new BazaarDataOrigin.OrderFilled(2_000L));

            assertTrue(outcome.changed());
            assertTrue(outcome.hasEvictions());
            assertTrue(outcome.covers(PriceType.INSTASELL, 100.0));
            assertFalse(outcome.covers(new PriceGroup(PriceType.INSTASELL, 95.0)));

            var group100 = new PriceGroup(PriceType.INSTASELL, 100.0);
            var group90 = new PriceGroup(PriceType.INSTASELL, 90.0);
            assertInstanceOf(BookMutation.MutationOutcome.LevelObservation.ProvenAbsent.class, outcome.observe(group100));
            assertInstanceOf(BookMutation.MutationOutcome.LevelObservation.Unknown.class, outcome.observe(group90));

            var attr = outcome.attributedAt(new PriceGroup(PriceType.INSTASELL, 95.0));
            assertEquals(Set.of(filledId), attr);
            assertTrue(attr.contains(filledId));
            assertFalse(attr.contains(UUID.randomUUID()));
        }
    }

    // ── Method Sources ────────────────────────────────────────────────────

    static Stream<CollapseCase> factoryCollapseCases() {
        UUID orderId = UUID.randomUUID();
        return Stream.of(
                CollapseCase.collapsesToNone("zero place collapses to none", BookMutation.place(PriceType.INSTASELL, 10.0, 0)),
                CollapseCase.collapsesToNone("negative place collapses to none", BookMutation.place(TransactionType.BUY_ORDER, 10.0, -5)),
                CollapseCase.collapsesToNone("zero filled collapses to none", BookMutation.filled(orderId, PriceType.INSTASELL, 10.0, 0, false)),
                CollapseCase.collapsesToNone("zero withdrawn collapses to none", BookMutation.withdrawn(PriceType.INSTABUY, 10.0, 0)),
                CollapseCase.collapsesToNone("zero walk collapses to none", BookMutation.walk(PriceType.INSTABUY, 0L)),
                CollapseCase.collapsesToNone("zero walkUpTo collapses to none", BookMutation.walkUpTo(TransactionType.SELL_OFFER, 0L, 5.0)),
                CollapseCase.collapsesToNone("empty floor collapses to none", BookMutation.floor(PriceType.INSTASELL, Map.of())),
                CollapseCase.doesNotCollapse(
                        "zero-delta reconcile does not collapse",
                        BookMutation.reconcile(
                                PriceType.INSTASELL,
                                10.0,
                                0L,
                                0,
                                PriceLevel.Occupancy.of(500L, 1),
                                new BookMutation.Reconcile.ResidualBounds(-10L, 10L),
                                BookMutation.none(),
                                Set.of()))
        );
    }

    record CollapseCase(String label, BookMutation<BazaarDataOrigin.OrderPlaced> mutation, boolean expectsNone) {
        @Override
        public String toString() {
            return label;
        }

        static CollapseCase collapsesToNone(String label, BookMutation<BazaarDataOrigin.OrderPlaced> mutation) {
            return new CollapseCase(label, mutation, true);
        }

        static CollapseCase doesNotCollapse(String label, BookMutation<BazaarDataOrigin.OrderPlaced> mutation) {
            return new CollapseCase(label, mutation, false);
        }
    }
}
