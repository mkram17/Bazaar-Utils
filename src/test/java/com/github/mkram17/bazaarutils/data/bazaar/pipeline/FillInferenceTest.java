package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("FillInference")
class FillInferenceTest {
    private static final double PRICE = 100.0;
    private static final String PRODUCT_ID = "INF";
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

    @org.junit.jupiter.api.Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @org.junit.jupiter.api.Order(2)
    @RegisterExtension
    final TestEventBusFixture eventBus = TestEventBusFixture.extension();

    @org.junit.jupiter.api.Order(3)
    @RegisterExtension
    final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

    @org.junit.jupiter.api.Order(4)
    @RegisterExtension
    final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(() -> 1_000_000_000L);

    @org.junit.jupiter.api.Order(5)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Absence observation and ownership exclusivity")
    class AbsenceAndExclusivity {
        @Test
        @DisplayName("vanished level infers full fill only under ProvenAbsent, never Unknown")
        void vanishedLevelInfersFullFillOnlyUnderProvenAbsentNeverUnknown() {
            var order = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 500, 1_000L);
            orderStore.seed(PROFILE, order);
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(7_000L);

            // Non-exhaustive 30-level read through 110.0 does NOT cover 100.0 for INSTASELL (bids descend!)
            List<PriceLevel<BazaarDataOrigin.ApiSnapshot>> thirtyBidsAbove = IntStream.range(0, 30)
                    .mapToObj(index -> BookFixtures.apiLevel(140.0 - index, 10L, 1, 7_000L))
                    .toList();
            var unknownOutcome = BookMutation.splice(PriceType.INSTASELL, thirtyBidsAbove).apply(PRODUCT_ID, apiOrigin);
            assertInstanceOf(BookMutation.MutationOutcome.LevelObservation.Unknown.class,
                    unknownOutcome.observe(PriceType.INSTASELL, PRICE));
            var resUnknown = FillInference.settle(List.of(unknownOutcome), apiOrigin, FillInference.Eligibility.forSession(0L));
            assertTrue(resUnknown.changedProducts().isEmpty());

            // Exhaustive splice without PRICE proves it absent -> full fill inferred
            var provenOutcome = BookMutation.splice(PriceType.INSTASELL, List.<PriceLevel<BazaarDataOrigin.ApiSnapshot>>of())
                    .apply(PRODUCT_ID, new BazaarDataOrigin.ApiSnapshot(8_000L));
            var resProven = FillInference.settle(List.of(provenOutcome), new BazaarDataOrigin.ApiSnapshot(8_000L), FillInference.Eligibility.forSession(0L));
            assertEquals(Set.of(PRODUCT_ID), resProven.changedProducts());
            var updated = UserOrdersStorage.orders(PROFILE).getFirst();
            assertEquals(500, updated.filledAmount());
            assertTrue(updated.progress().isPredicted());
            assertTrue(updated.isFilled());
            assertTrue(OrderResolutionAudit.recent().stream()
                    .anyMatch(entry -> entry.order() != null && PRODUCT_ID.equals(entry.order().productId()) && entry.path().startsWith("level-vanished")));
        }

        @Test
        @DisplayName("truncated order sits inside trust band with zero inference and infers below minVolume")
        void truncatedOrderSitsInsideTrustBandAndInfersBelowMinVolume() {
            var trunc = OrderFixtures.buy(PRODUCT_ID)
                    .price(PRICE)
                    .amount(10_000)
                    .fill(UnitCount.fromItemWire(1_400, "1.4k"))
                    .status(new OrderStatus.Partial(1_000L, 1_000L))
                    .placedAt(1_000L)
                    .build();
            // unfilled is [8_501, 8_600, 8_650]
            orderStore.seed(PROFILE, trunc);
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(7_000L);

            // Inside [8_501, 8_650] -> no-op
            var insideOutcome = BookMutation.splice(PriceType.INSTASELL, List.of(BookFixtures.apiLevel(PRICE, 8_520L, 1, 7_000L)))
                    .apply(PRODUCT_ID, apiOrigin);
            assertTrue(FillInference.settle(List.of(insideOutcome), apiOrigin, FillInference.Eligibility.forSession(0L))
                    .changedProducts().isEmpty());

            // Below minVolume (8_401 < 8_501) -> reconciles nominal shortfall to exact book level (10_000 - 8_401 = 1_599)
            var apiOrigin2 = new BazaarDataOrigin.ApiSnapshot(8_000L);
            var belowOutcome = BookMutation.splice(PriceType.INSTASELL, List.of(BookFixtures.apiLevel(PRICE, 8_401L, 1, 8_000L)))
                    .apply(PRODUCT_ID, apiOrigin2);
            var settled = FillInference.settle(List.of(belowOutcome), apiOrigin2, FillInference.Eligibility.forSession(0L));
            assertEquals(Set.of(PRODUCT_ID), settled.changedProducts());
            var updated = UserOrdersStorage.orders(PROFILE).getFirst();
            assertEquals(1_599, updated.filledAmount());
            assertTrue(updated.progress().isPredicted());
        }

        @Test
        @DisplayName("VOLUME_AND_COUNT blocks inference when orderCount exceeds expected while VOLUME_ONLY allows it")
        void volumeAndCountBlocksInferenceWhileVolumeOnlyAllowsIt() {
            var order = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 1_000, 1_000L);
            orderStore.seed(PROFILE, order);
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(7_000L);
            var outcome = BookMutation.splice(PriceType.INSTASELL, List.of(BookFixtures.apiLevel(PRICE, 700L, 2, 7_000L)))
                    .apply(PRODUCT_ID, apiOrigin);

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_AND_COUNT);
            assertTrue(FillInference.settle(List.of(outcome), apiOrigin, FillInference.Eligibility.forSession(0L))
                    .changedProducts().isEmpty());

            PriceLevel.OWNERSHIP_BASIS.set(PriceLevel.Basis.VOLUME_ONLY);
            var settled = FillInference.settle(List.of(outcome), apiOrigin, FillInference.Eligibility.forSession(0L));
            assertEquals(Set.of(PRODUCT_ID), settled.changedProducts());
            assertEquals(300, UserOrdersStorage.orders(PROFILE).getFirst().filledAmount());
        }
    }

    @Nested
    @DisplayName("Attribution routing and FIFO ordering")
    class AttributionAndFifo {
        @Test
        @DisplayName("non-double-subtraction routes residual to unattributed sibling first then attributed residual")
        void attributionNonDoubleSubtractionRoutesResidualToSiblingThenAttributed() {
            var attributedOrder = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 500, 1_000L);
            var sibling = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 300, 1_500L);
            orderStore.seed(PROFILE, attributedOrder, sibling);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 800L, 2).seed();

            var origin = new BazaarDataOrigin.OrderFilled(2_000L);
            // attributedOrder advances 100 in primary storage, book decrements 500 (100 attributed + 400 extra)
            // Remaining unfilled: attributedOrder=400, sibling=300; book=300 -> shortfall = 400.
            // Unattributed sibling takes 300 ("level-delta"), remaining 100 falls back to attributedOrder (":attributed-residual").
            var primaryAfter = attributedOrder.withConfirmedFill(100, origin);
            var bookMut = BookMutation.<BazaarDataOrigin.OrderFilled>filled(attributedOrder.id(), PriceType.INSTASELL, PRICE, 100, false)
                    .then(BookMutation.walkUpTo(PriceType.INSTASELL, 400L, PRICE));
            var outcome = bookMut.apply(PRODUCT_ID, origin);

            var applyResult = FillInference.applyAndSettle(
                    PROFILE,
                    List.of(outcome),
                    origin,
                    UserOrdersStorage.StorageOp.replace(attributedOrder, ignored -> primaryAfter));

            // Events are deferred until postEvents() is called
            assertTrue(eventBus.emittedEvents(UserOrderEvent.class).isEmpty());
            assertEquals(2, applyResult.settled().events().size());
            applyResult.settled().postEvents();
            assertEquals(2, eventBus.emittedEvents(UserOrderEvent.class).size());

            var finalOrders = applyResult.finalOrders(PROFILE);
            assertEquals(200, Order.findById(finalOrders, attributedOrder.id()).orElseThrow().filledAmount());
            assertEquals(300, Order.findById(finalOrders, sibling.id()).orElseThrow().filledAmount());

            var audit = OrderResolutionAudit.recent();
            assertTrue(audit.stream().anyMatch(entry -> entry.order() != null
                    && sibling.id().equals(entry.order().id())
                    && entry.path().startsWith("level-delta(")));
            assertTrue(audit.stream().anyMatch(entry -> entry.order() != null
                    && attributedOrder.id().equals(entry.order().id())
                    && entry.path().startsWith("level-delta:attributed-residual(")));
        }

        @Test
        @DisplayName("multi-profile union splits same-price shortfall across profiles in FIFO order")
        void multiProfileSamePriceOrdersSettleInFifoOrder() {
            String productId = "INF_LIVE";
            var order = OrderFixtures.buyOrder(productId, PRICE, 500, 1_000L);
            orderStore.seed(PROFILE, order);

            var origin = new BazaarDataOrigin.ApiSnapshot(7_000L);
            var outcome = BookMutation.splice(PriceType.INSTASELL, List.of(BookFixtures.apiLevel(PRICE, 200L, 1, 7_000L)))
                    .apply(productId, origin);

            ProfileKey profileB = RequestFixtures.profile("ProfileB");
            var orderB = OrderFixtures.buyOrder(productId, PRICE, 500, 1_200L);
            orderStore.seed(profileB, orderB);

            // Combined expected = 1000, book = 200 -> shortfall 800 split FIFO (500 to order, 300 to orderB)
            var settled = FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.forSession(0L));
            assertEquals(500, Order.findById(settled.committedByProfile().get(PROFILE), order.id()).orElseThrow().filledAmount());
            assertEquals(300, Order.findById(settled.committedByProfile().get(profileB), orderB.id()).orElseThrow().filledAmount());
        }
    }

    @Nested
    @DisplayName("Deferred events, eligibility, and order guards")
    class DeferredEventsAndGuards {
        @Test
        @DisplayName("skips unknown-price, post-observation, and already-expired orders")
        void unknownPricePostObservationAndExpiredOrdersAreSkipped() {
            var unknownPrice = OrderFixtures.buy(PRODUCT_ID)
                    .unknownPrice()
                    .amount(200)
                    .slot(OrderSlotPosition.Unknown.INSTANCE)
                    .placedAt(1_000L)
                    .build();
            var futureUpdated = OrderFixtures.buy(PRODUCT_ID)
                    .price(PRICE)
                    .amount(200)
                    .placedAt(1_000L)
                    .lastUpdatedAt(10_000L)
                    .expiresAt(20_000L)
                    .build();
            var alreadyExpired = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 200, 1_000L).withExpiresAt(7_000L);
            orderStore.seed(PROFILE, unknownPrice, futureUpdated, alreadyExpired);

            var origin = new BazaarDataOrigin.ApiSnapshot(7_000L);
            var outcome = BookMutation.splice(PriceType.INSTASELL, List.<PriceLevel<BazaarDataOrigin.ApiSnapshot>>of())
                    .apply(PRODUCT_ID, origin);

            var settled = FillInference.settle(List.of(outcome), origin, FillInference.Eligibility.forSession(0L));
            assertTrue(settled.changedProducts().isEmpty());
        }

        @Test
        @DisplayName("SESSION eligibility gates pre-session Present orders while allowing ProvenAbsent and in-session orders")
        void sessionEligibilityGatesPreSessionPresentOrders() {
            TimeUtil.ON_INIT.onModuleInit();
            try {
                long sessionStart = TimeUtil.getModInitEpochMs();

                var preSession = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 500, sessionStart - 4_000L);
                var inSession = OrderFixtures.buyOrder(PRODUCT_ID, 90.0, 500, sessionStart + 1_000L);
                orderStore.seed(PROFILE, preSession, inSession);

                // Present partial delta at PRICE (pre-session -> skipped) and 90.0 (in-session -> inferred)
                var origin1 = new BazaarDataOrigin.ApiSnapshot(sessionStart + 7_000L);
                var outcome1 = BookMutation.splice(
                        PriceType.INSTASELL,
                        List.of(
                                BookFixtures.apiLevel(PRICE, 200L, 1, sessionStart + 7_000L),
                                BookFixtures.apiLevel(90.0, 200L, 1, sessionStart + 7_000L)))
                        .apply(PRODUCT_ID, origin1);
                var res1 = FillInference.settle(List.of(outcome1), origin1, FillInference.Eligibility.SESSION);
                assertEquals(1, res1.events().size());
                assertEquals(inSession.id(), res1.events().getFirst().getOrder().id());

                // Vanished ProvenAbsent at PRICE allows even pre-session order
                var origin2 = new BazaarDataOrigin.ApiSnapshot(sessionStart + 8_000L);
                var outcome2 = BookMutation.splice(PriceType.INSTASELL, List.<PriceLevel<BazaarDataOrigin.ApiSnapshot>>of())
                        .apply(PRODUCT_ID, origin2);
                var res2 = FillInference.settle(List.of(outcome2), origin2, FillInference.Eligibility.SESSION);
                assertTrue(res2.events().stream().anyMatch(event -> event.getOrder().id().equals(preSession.id())));
            } finally {
                MinecraftTestSupport.resetSessionTimer();
            }
        }

        @Test
        @DisplayName("grace-rejected PageSummary suppresses absence coverage and skips fill inference")
        void graceRejectedPageSummarySuppressesAbsenceAndInference() {
            var order = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 500, 1_000L);
            orderStore.seed(PROFILE, order);

            // Fresh ApiSnapshot at t=10_000 confirms 500 volume at PRICE.
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(10_000L);
            BookFixtures.product(PRODUCT_ID).origin(apiOrigin).bid(PRICE, 500L, 1).seed();

            // Stale empty PageSummary within 2,500ms cache grace of ApiSnapshot is rejected -> effectiveCoverage == NONE.
            var stalePageOrigin = new BazaarDataOrigin.PageSummary(11_000L);
            var outcome = BookMutation.splice(PriceType.INSTASELL, List.<PriceLevel<BazaarDataOrigin.PageSummary>>of())
                    .apply(PRODUCT_ID, stalePageOrigin);

            assertFalse(outcome.hasEvictions());
            var settled = FillInference.settle(List.of(outcome), stalePageOrigin, FillInference.Eligibility.forSession(0L));
            assertTrue(settled.changedProducts().isEmpty());
            assertEquals(0, UserOrdersStorage.orders(PROFILE).getFirst().filledAmount());
        }

        @Test
        @DisplayName("PageSummary respects its own graceMs against freshly placed orders")
        void pageSummaryRespectsSettleGraceMsAgainstFreshOrders() {
            var order = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 500, 10_000L);
            orderStore.seed(PROFILE, order);

            // PageSummary 1,000ms after placement (< 2,500ms CACHE_GRACE_MS) must not infer fill.
            var pageOrigin = new BazaarDataOrigin.PageSummary(11_000L);
            var outcome = BookMutation.splice(PriceType.INSTASELL, List.<PriceLevel<BazaarDataOrigin.PageSummary>>of())
                    .apply(PRODUCT_ID, pageOrigin);
            var settled = FillInference.settle(List.of(outcome), pageOrigin, FillInference.Eligibility.forSession(0L));
            assertTrue(settled.changedProducts().isEmpty());
            assertEquals(0, UserOrdersStorage.orders(PROFILE).getFirst().filledAmount());
        }
    }
}
