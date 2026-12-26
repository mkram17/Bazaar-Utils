package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.BazaarUtilsEnvironment;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.TestEventBusFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BazaarDataRegistryFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderResolutionAuditFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderRefund;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderSettlement")
class OrderSettlementTest {
    private static final double PRICE = 100.0;
    private static final double OTHER_PRICE = 100.5;
    private static final double AHEAD_PRICE = 95.0;
    private static final String PRODUCT_ID = "SETTLE";
    private static final String SECOND_PRODUCT_ID = "SETTLE_B";
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Pure helpers and multi-profile open projection")
    class PureHelpersAndProjection {
        @Test
        @DisplayName("staysOnSameLevel and isSettlingTruncation classify order transitions")
        void staysOnSameLevelAndIsSettlingTruncationClassifyTransitions() {
            var truncBuy = truncatedOrder("P_HELP", TransactionType.Side.BUY, PRICE, 1_000L);
            var stillTrunc = truncBuy.withConfirmedFill(600, new BazaarDataOrigin.OrderFilled(2_000L));
            var exactFill = OrderFixtures.withFill(
                    truncBuy,
                    UnitCount.exact(1_447),
                    new OrderStatus.Partial(1_000L, 2_000L));
            var cancelled = truncBuy.cancelled(new BazaarDataOrigin.OrderCancelled(2_000L));
            var repriced = OrderFixtures.withPrice(truncBuy, PriceInfo.exact(OTHER_PRICE));
            var exactOpen = OrderFixtures.buyOrder("P_HELP", PRICE, 5_000, 1_000L);

            assertTrue(OrderSettlement.staysOnSameLevel(truncBuy, stillTrunc));
            assertFalse(OrderSettlement.staysOnSameLevel(truncBuy, cancelled));
            assertFalse(OrderSettlement.staysOnSameLevel(truncBuy, repriced));

            assertFalse(OrderSettlement.isSettlingTruncation(truncBuy, stillTrunc));
            assertFalse(OrderSettlement.isSettlingTruncation(exactOpen, exactOpen.cancelled(new BazaarDataOrigin.OrderCancelled(2_000L))));
            assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, exactFill));
            assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, cancelled));
            assertTrue(OrderSettlement.isSettlingTruncation(truncBuy, repriced));
        }

        @Test
        @DisplayName("projectOpenAfter updates active profile orders and preserves sibling profiles")
        void projectOpenAfterUpdatesActiveProfileAndPreservesOtherProfiles() {
            ProfileKey active = RequestFixtures.profile("Active");
            ProfileKey other = RequestFixtures.profile("Other");
            ProfileKey fresh = RequestFixtures.profile("Fresh");

            var activeUpdateBefore = OrderFixtures.buyOrder("P_HELP", PRICE, 1_000, 100L);
            var activeUpdateAfter = activeUpdateBefore.withConfirmedFill(200, new BazaarDataOrigin.OrderFilled(500L));
            var activeEvictBefore = OrderFixtures.buyOrder("P_HELP", PRICE, 800, 200L);
            var activeEvictAfter = activeEvictBefore.cancelled(new BazaarDataOrigin.OrderCancelled(500L));
            var activeSwapBuy = OrderFixtures.buy("P_HELP").price(PRICE).amount(300).placedAt(100L).filledAt(400L).build();
            var activeSwapClaimed = activeSwapBuy.withClaim(300, new BazaarDataOrigin.OrderFlipped(500L));
            var activeSwapSell = OrderFixtures.sellOrder("P_HELP", 120.0, 300, 500L);
            var placedNew = OrderFixtures.buyOrder("P_HELP", 90.0, 400, 500L);
            var otherOpen = OrderFixtures.buyOrder("P_HELP", PRICE, 5_000, 100L);

            Map<ProfileKey, List<Order>> allKnown = Map.of(
                    active, List.of(activeUpdateBefore, activeEvictBefore, activeSwapBuy),
                    other, List.of(otherOpen));
            List<OrderSettlement.ProductBatch<BazaarDataOrigin.UserPositionEvent>> batches = List.of(
                    new OrderSettlement.ProductBatch<>("P_HELP", List.of(
                            OrderDelta.Update.fill(activeUpdateBefore, activeUpdateAfter, BookMutation.none()),
                            new OrderDelta.Evict<>(activeEvictBefore, activeEvictAfter, BookMutation.none()),
                            new OrderDelta.Swap<>(activeSwapBuy, activeSwapClaimed, activeSwapSell, BookMutation.none()),
                            new OrderDelta.Place<>(placedNew, BookMutation.none()))));

            var projected = OrderSettlement.projectOpenAfter(allKnown, active, batches);
            assertTrue(projected.contains(activeUpdateAfter));
            assertFalse(projected.contains(activeEvictAfter));
            assertTrue(projected.contains(activeSwapSell));
            assertTrue(projected.contains(placedNew));
            assertTrue(projected.contains(otherOpen));

            // Fresh profile absent from allKnown still receives placed orders
            var freshPlaced = OrderFixtures.buyOrder("P_HELP", 88.0, 250, 500L);
            var freshProjected = OrderSettlement.projectOpenAfter(
                    allKnown,
                    fresh,
                    List.of(new OrderSettlement.ProductBatch<>("P_HELP", List.of(new OrderDelta.Place<>(freshPlaced, BookMutation.none())))));
            assertTrue(freshProjected.contains(freshPlaced));
            assertTrue(freshProjected.contains(otherOpen));
        }
    }

    @Nested
    @DisplayName("Sole and sibling exits")
    class SoleAndSiblingExits extends SettlementFixtureBase {
        @Test
        @DisplayName("sole truncated order exits cleanly when true unfilled exceeds nominal")
        void soleTruncatedExitsWhenTrueUnfilledExceedsNominal() {
            var order = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, order);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_630L, 1).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var delta = new OrderDelta.Evict<>(order, order.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            assertTrue(result.bookChanged(PRODUCT_ID));
            assertTrue(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).isEmpty());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("sole truncated order exits cleanly when true unfilled is below nominal")
        void soleTruncatedExitsWhenTrueUnfilledIsBelowNominal() {
            var order = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, order);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_553L, 1).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var delta = new OrderDelta.Evict<>(order, order.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            assertTrue(result.bookChanged(PRODUCT_ID));
            assertTrue(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).isEmpty());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("truncated exit preserves exact same-profile sibling volume without inference")
        void truncatedExitsAlongsideExactSameProfileSibling() {
            var exiting = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var sibling = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 5_000, 1_100L);
            orderStore.seed(PROFILE, exiting, sibling);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 13_553L, 2).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var delta = new OrderDelta.Evict<>(exiting, exiting.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            var level = registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE);
            assertEquals(5_000L, level.totalVolume());
            assertEquals(1, level.orderCount());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("multi-profile sibling on same level is protected via projectOpenAfter")
        void multiProfileSiblingProtectedViaProjectOpenAfter() {
            ProfileKey profileB = RequestFixtures.profile("ProfileB");
            var exitingA = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var siblingB = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 5_000, 1_100L);
            orderStore.seed(PROFILE, exitingA);
            orderStore.seed(profileB, siblingB);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 13_553L, 2).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var delta = new OrderDelta.Evict<>(exitingA, exitingA.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            var level = registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE);
            assertEquals(5_000L, level.totalVolume());
            assertEquals(1, level.orderCount());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("external order presence falls back to nominal decrement")
        void externalOrderGuardFallsBackToNominalDecrement() {
            var exiting = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, exiting);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 9_640L, 2).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var delta = new OrderDelta.Evict<>(exiting, exiting.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            OrderSettlement.commit(PROFILE, delta, origin);

            var level = registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE);
            assertEquals(1_040L, level.totalVolume());
            assertEquals(1, level.orderCount());
        }

        @Test
        @DisplayName("two simultaneous truncated siblings exit together without residual")
        void twoSimultaneousTruncatedSiblingsExitTogether() {
            var order1 = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var order2 = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_100L);
            orderStore.seed(PROFILE, order1, order2);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 17_270L, 2).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var delta1 = new OrderDelta.Evict<>(order1, order1.cancelled(origin), BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var delta2 = new OrderDelta.Evict<>(order2, order2.cancelled(origin), BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var result = OrderSettlement.commit(PROFILE, List.of(delta1, delta2), origin,
                    delta1.toStorageOp().then(delta2.toStorageOp()));

            assertTrue(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).isEmpty());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("swap places newSell onto same price as exiting truncated sell cleanly")
        void swapPlacesNewSellOntoSamePriceAsExitingTruncatedSell() {
            var exitingSell = truncatedOrder(PRODUCT_ID, TransactionType.Side.SELL, PRICE, 1_000L);
            var filledBuy = OrderFixtures.buy(PRODUCT_ID).price(80.0).amount(500).placedAt(900L).filledAt(1_200L).build();
            orderStore.seed(PROFILE, exitingSell, filledBuy);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).ask(PRICE, 8_640L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var evictSell = new OrderDelta.Evict<>(exitingSell, exitingSell.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTABUY, PRICE, 8_600));
            var newSell = OrderFixtures.sellOrder(PRODUCT_ID, PRICE, 500, 2_000L);
            var swap = new OrderDelta.Swap<>(
                    filledBuy,
                    filledBuy.withClaim(500, origin),
                    newSell,
                    BookMutation.place(PriceType.INSTABUY, PRICE, 500));

            var result = OrderSettlement.commit(PROFILE, List.of(evictSell, swap), origin,
                    evictSell.toStorageOp().then(swap.toStorageOp()));

            var level = registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTABUY).get(PRICE);
            assertEquals(500L, level.totalVolume());
            assertEquals(1, level.orderCount());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("exiting truncated order preserves or clamps remaining truncated sibling without false inference")
        void exitingTruncatedPreservesOrClampsRemainingTruncatedSiblingWithoutFalseInference() {
            // Case A: 17,153 -> preserves exact 8,553 inside [8,501, 8,650]
            var exitingA = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var remainingA = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_100L);
            orderStore.seed(PROFILE, exitingA, remainingA);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 17_153L, 2).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var resA = OrderSettlement.commit(
                    PROFILE,
                    new OrderDelta.Evict<>(exitingA, exitingA.cancelled(origin), BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600)),
                    origin);
            assertEquals(8_553L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertTrue(resA.inferredEvents().isEmpty());

            // Case B: 17,063 -> clamps 8,463 up to minVolume 8,501 with zero false inference
            var exitingB = truncatedOrder(SECOND_PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var remainingB = truncatedOrder(SECOND_PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_100L);
            orderStore.seed(PROFILE, exitingB, remainingB);
            BookFixtures.product(SECOND_PRODUCT_ID).apiAt(1_000L).bid(PRICE, 17_063L, 2).seed();

            var resB = OrderSettlement.commit(
                    PROFILE,
                    new OrderDelta.Evict<>(exitingB, exitingB.cancelled(origin), BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600)),
                    origin);
            assertEquals(8_501L, registry.productData(SECOND_PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertTrue(resB.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("real fill on exact sibling outside trust band declines reconcile and triggers fill inference")
        void realFillOnExactSiblingOutsideTrustBandDeclinesReconcileAndTriggersInference() {
            var exiting = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var sibling = OrderFixtures.buyOrder(PRODUCT_ID, PRICE, 5_000, 1_100L);
            orderStore.seed(PROFILE, exiting, sibling);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 13_353L, 2).seed();

            var origin = new BazaarDataOrigin.OrderFilled(2_000L);
            var delta = OrderDelta.Update.fill(exiting, exiting.withConfirmedFill(8_600, origin),
                    BookMutation.filled(exiting.id(), PriceType.INSTASELL, PRICE, 8_600, true));
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            assertEquals(4_753L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertEquals(1, result.inferredEvents().size());
            var partial = assertInstanceOf(UserOrderEvent.PartiallyFilled.class, result.inferredEvents().getFirst());
            assertEquals(247, partial.getFilledDelta());
        }
    }

    @Nested
    @DisplayName("Chat claim, cancel, and fill reconciliation")
    class ChatClaimCancelAndFillReconcile extends SettlementFixtureBase {
        @Test
        @DisplayName("commit() defers inferred events until postInferredEvents() is called")
        void commitDefersInferredEventsUntilPostInferredEventsIsCalled() {
            String productId = "DEFER_INF";
            ProfileKey otherProfile = RequestFixtures.profile("OtherProfile");
            var victim = OrderFixtures.buyOrder(productId, PRICE, 500, 100L);
            orderStore.seed(otherProfile, victim);
            BookFixtures.product(productId).apiAt(1_000L).bid(PRICE, 1_500L, 2).seed();

            var exiting = OrderFixtures.buyOrder(productId, PRICE, 1_000, 100L);
            orderStore.seed(PROFILE, exiting);
            var origin = new BazaarDataOrigin.OrderFilled(2_000L);
            // Fill removes 1_000 plus extra 200 drained earlier -> leaves 300 on level (< victim's 500)
            var mut = BookMutation.<BazaarDataOrigin.OrderFilled>filled(exiting.id(), PriceType.INSTASELL, PRICE, 1_000, true)
                    .then(BookMutation.walkUpTo(PriceType.INSTASELL, 200L, PRICE));
            var delta = OrderDelta.Update.fill(exiting, exiting.withConfirmedFill(1_000, origin), mut);

            var result = OrderSettlement.commit(PROFILE, delta, origin);
            assertTrue(result.bookChanged(productId));
            assertTrue(result.anyChanged());
            assertFalse(result.inferredEvents().isEmpty());
            assertTrue(eventBus.emittedEvents(UserOrderEvent.class).isEmpty());

            result.postInferredEvents();
            assertEquals(result.inferredEvents().size(), eventBus.emittedEvents(UserOrderEvent.class).size());
        }

        @Test
        @DisplayName("chat claim with fillGap settles truncated order to exact without spurious book mutation")
        void chatClaimWithFillGapSettlesTruncatedToExactCleanly() {
            var base = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, base);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_553L, 1).seed();

            var origin = new BazaarDataOrigin.OrderClaimed(2_000L);
            var claimDelta = OrderRequest.Claim.compose(base, 1_447, origin);
            var result = OrderSettlement.commit(PROFILE, claimDelta, origin);

            assertFalse(result.bookChanged(PRODUCT_ID));
            assertEquals(8_553L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("zero-delta truncation settlement reconciles stale book volume")
        void zeroDeltaTruncationSettlementReconcilesStaleBookVolume() {
            var base = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var exactAfter = OrderFixtures.withFill(
                    base,
                    UnitCount.exact(1_447),
                    new OrderStatus.Partial(1_000L, 2_000L));
            orderStore.seed(PROFILE, base);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_580L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var delta = OrderDelta.Update.of(base, exactAfter, BookMutation.<BazaarDataOrigin.OrdersScreen>none());
            var result = OrderSettlement.commit(PROFILE, delta, origin);

            assertTrue(result.bookChanged(PRODUCT_ID));
            assertEquals(8_553L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("chat cancel with exact OrderRefund.items against stale overlay vacates level")
        void chatCancelWithExactOrderRefundItemsAgainstStaleOverlayVacatesLevel() {
            var order = truncatedOrder(PRODUCT_ID, TransactionType.Side.SELL, PRICE, 1_000L);
            orderStore.seed(PROFILE, order);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).ask(PRICE, 8_600L, 1).seed();

            var origin = new BazaarDataOrigin.OrderCancelled(2_000L);
            var cancelDelta = OrderRequest.Cancel.compose(order, origin, OrderRefund.items(8_553));
            var result = OrderSettlement.commit(PROFILE, cancelDelta, origin);

            assertTrue(result.bookChanged(PRODUCT_ID));
            assertTrue(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTABUY).isEmpty());
            assertTrue(result.inferredEvents().isEmpty());
        }

        @Test
        @DisplayName("OrderFilled with evictAhead vacates level, drains ahead, and preserves attribution")
        void orderFilledWithEvictAheadVacatesLevelDrainsAheadAndPreservesAttribution() {
            var target = truncatedOrder(PRODUCT_ID, TransactionType.Side.SELL, PRICE, 1_000L);
            orderStore.seed(PROFILE, target);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).ask(AHEAD_PRICE, 200L, 1).seed();
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).ask(PRICE, 8_620L, 1).seed();

            var origin = new BazaarDataOrigin.OrderFilled(2_000L);
            var filled = target.withConfirmedFill(8_600, origin);
            var mut = BookMutation.<BazaarDataOrigin.OrderFilled>filled(target.id(), PriceType.INSTABUY, PRICE, 8_600, true)
                    .then(BookMutation.evictAhead(PriceType.INSTABUY, PRICE));
            var delta = OrderDelta.Update.fill(target, filled, mut);

            var compiled = OrderSettlement.reconcileMutation(PRODUCT_ID, List.of(delta), List.of());
            var outcome = compiled.apply(PRODUCT_ID, origin);
            assertTrue(outcome.hasEvictions());
            assertTrue(outcome.attributedAt(new PriceGroup(PriceType.INSTABUY, PRICE)).contains(target.id()));
            assertTrue(outcome.book().tradableLevels(PriceType.INSTABUY).isEmpty());
        }

        @Test
        @DisplayName("simultaneous expiry and fill vacates level cleanly")
        void simultaneousExpiryAndFillVacatesLevelCleanly() {
            var order = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, order);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_620L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var after = order.withConfirmedFill(600, origin).expired(origin);
            var mut = BookMutation.<BazaarDataOrigin.OrdersScreen>filled(order.id(), PriceType.INSTASELL, PRICE, 600, false)
                    .then(BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_000));
            var delta = OrderDelta.Update.of(order, after, mut);

            OrderSettlement.commit(PROFILE, delta, origin);
            assertTrue(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).isEmpty());
        }

        @Test
        @DisplayName("repriced truncated order vacates old price level and seeds new price level")
        void repricedTruncatedOrderVacatesOldPriceLevel() {
            var order = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            orderStore.seed(PROFILE, order);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_620L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var repriced = OrderFixtures.withPrice(order, PriceInfo.exact(OTHER_PRICE));
            var mut = BookMutation.<BazaarDataOrigin.OrdersScreen>withdrawn(PriceType.INSTASELL, PRICE, 8_600)
                    .then(BookMutation.place(PriceType.INSTASELL, OTHER_PRICE, 8_600));
            OrderSettlement.commit(PROFILE, OrderDelta.Update.of(order, repriced, mut), origin);

            assertNull(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE));
            assertEquals(8_600L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(OTHER_PRICE).totalVolume());
        }

        @Test
        @DisplayName("non-settling partial-to-partial fill uses nominal decrement")
        void nonSettlingPartialToPartialUsesNominalDecrement() {
            var before = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var after = OrderFixtures.withFill(before, UnitCount.fromItemWire(2_000, "2.0k"), new OrderStatus.Partial(1_000L, 2_000L));
            orderStore.seed(PROFILE, before);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_553L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var delta = OrderDelta.Update.fill(before, after,
                    BookMutation.filled(before.id(), PriceType.INSTASELL, PRICE, 600, false));
            OrderSettlement.commit(PROFILE, delta, origin);

            assertEquals(7_953L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
        }
    }

    @Nested
    @DisplayName("Walk, floor, and book-only phase ordering")
    class WalkAndFloorPhaseOrdering extends SettlementFixtureBase {
        @Test
        @DisplayName("same-batch crossing walk runs after settling reconcile so vacated level is skipped")
        void sameBatchCrossingWalkRunsAfterSettlingReconcileSoVacatedLevelIsSkipped() {
            var exitingBuy = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var crossingSell = OrderFixtures.sellOrder(PRODUCT_ID, 90.0, 500, 2_000L);
            orderStore.seed(PROFILE, exitingBuy);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_620L, 1).seed();
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(90.0, 1_000L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var evictBuy = new OrderDelta.Evict<>(exitingBuy, exitingBuy.cancelled(origin),
                    BookMutation.withdrawn(PriceType.INSTASELL, PRICE, 8_600));
            var placeCross = new OrderDelta.Place<>(crossingSell,
                    BookMutation.walkUpTo(PriceType.INSTASELL, 500L, 90.0));

            OrderSettlement.commit(PROFILE, List.of(evictBuy, placeCross), origin,
                    evictBuy.toStorageOp().then(placeCross.toStorageOp()));

            assertNull(registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE));
            assertEquals(500L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(90.0).totalVolume());
        }

        @Test
        @DisplayName("four-phase leaf ordering places Floor after Decrement, Reconcile, and Walk")
        void fourPhaseLeafOrderingPlacesFloorAfterReconcileAndWalk() {
            var exiting = truncatedOrder(PRODUCT_ID, TransactionType.Side.BUY, PRICE, 1_000L);
            var siblingAt90 = OrderFixtures.buyOrder(PRODUCT_ID, 90.0, 1_000, 1_000L);
            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");

            var delta1 = new OrderDelta.Evict<>(exiting, exiting.cancelled(origin),
                    BookMutation.<BazaarDataOrigin.OrdersScreen>withdrawn(PriceType.INSTASELL, PRICE, 8_600)
                            .then(BookMutation.walkUpTo(PriceType.INSTASELL, 100L, 90.0))
                            .then(BookMutation.floor(PriceType.INSTASELL, Map.of(PRICE, PriceLevel.Occupancy.of(500L, 1)))));
            var delta2 = OrderDelta.Update.fill(siblingAt90,
                    siblingAt90.withConfirmedFill(50, origin),
                    BookMutation.<BazaarDataOrigin.OrdersScreen>filled(siblingAt90.id(), PriceType.INSTASELL, 90.0, 50, false));

            var compiled = OrderSettlement.reconcileMutation(PRODUCT_ID, List.<OrderDelta<BazaarDataOrigin.OrdersScreen>>of(delta1, delta2), List.of());
            var compound = assertInstanceOf(BookMutation.Compound.class, compiled);
            assertEquals(4, compound.mutations().size());
            assertInstanceOf(BookMutation.Decrement.class, compound.mutations().get(0));
            assertInstanceOf(BookMutation.Reconcile.class, compound.mutations().get(1));
            assertInstanceOf(BookMutation.Walk.class, compound.mutations().get(2));
            assertInstanceOf(BookMutation.Floor.class, compound.mutations().get(3));

            // Applying guarantees Floor runs last without poisoning Reconcile's seed
            orderStore.seed(PROFILE, exiting, siblingAt90);
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(PRICE, 8_620L, 1).seed();
            BookFixtures.product(PRODUCT_ID).apiAt(1_000L).bid(90.0, 1_000L, 1).seed();
            compiled.apply(PRODUCT_ID, origin);
            assertEquals(500L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertEquals(850L, registry.productData(PRODUCT_ID).tradableLevels(PriceType.INSTASELL).get(90.0).totalVolume());
        }

        @Test
        @DisplayName("commitBookOnly mutates book and floor without touching storage or inference")
        void commitBookOnlyMutatesBookAndFloorWithoutTouchingStorageOrInference() {
            String productId = "BOOK_ONLY";
            var stored = OrderFixtures.buyOrder(productId, PRICE, 500, 1_000L);
            orderStore.seed(PROFILE, stored);
            BookFixtures.product(productId).apiAt(1_000L).bid(PRICE, 500L, 1).seed();

            var origin = new BazaarDataOrigin.OrdersScreen(2_000L, "scr");
            var delta = OrderDelta.Update.fill(
                    stored,
                    stored.withConfirmedFill(100, origin),
                    BookMutation.filled(stored.id(), PriceType.INSTASELL, PRICE, 100, false));
            var changed = OrderSettlement.commitBookOnly(
                    List.of(new OrderSettlement.ProductBatch<>(
                            productId,
                            List.of(delta),
                            BookMutation.floor(PriceType.INSTASELL, Map.of(90.0, PriceLevel.Occupancy.of(200L, 1))))),
                    origin);

            assertEquals(Set.of(productId), changed);
            // Storage remained untouched
            assertEquals(0, UserOrdersStorage.orders(PROFILE).getFirst().filledAmount());
            assertEquals(400L, registry.productData(productId).tradableLevels(PriceType.INSTASELL).get(PRICE).totalVolume());
            assertEquals(200L, registry.productData(productId).tradableLevels(PriceType.INSTASELL).get(90.0).totalVolume());
        }
    }

    @Nested
    @DisplayName("Audit recording and flush")
    class AuditRecordingAndFlush {
        @TempDir
        Path tempConfigDir;

        @Test
        @DisplayName("does not record audit entries when storage apply throws")
        void doesNotRecordAuditWhenStorageApplyThrows() throws Exception {
            OrderResolutionAudit audit = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, () -> 100L);
            ProfileKey profile = new ProfileKey(UUID.randomUUID(), "TestProfile");
            BazaarDataOrigin.OrderPlaced origin = new BazaarDataOrigin.OrderPlaced(100L);

            Path modConfigDir = tempConfigDir.resolve(BazaarUtils.MOD_ID);

            OrderResolutionAudit.runWith(audit, () -> {
                try (MockedStatic<BazaarUtilsEnvironment> env = Mockito.mockStatic(BazaarUtilsEnvironment.class)) {
                    env.when(BazaarUtilsEnvironment::modConfigDir).thenReturn(modConfigDir);
                    env.when(BazaarUtilsEnvironment::modConfigDirOrTemp).thenReturn(modConfigDir);
                    OrderResolutionAudit.Batch batch = OrderResolutionAudit.newBatch();
                    batch.record(profile, OrderSettlementTest.class, "Placed 64x", "request", sampleOrder(100L));

                    assertThrows(
                            IllegalStateException.class,
                            () -> {
                                OrderSettlement.commit(
                                        profile,
                                        List.of(),
                                        origin,
                                        orders -> {
                                            throw new IllegalStateException("disk failed");
                                        });
                                batch.flush();
                            });
                }
            });

            assertTrue(audit.recentEntries().isEmpty());
        }

        @Test
        @DisplayName("flushes audit batch with injected clock exactly once")
        void batchFlushesWithInjectedAuditClockOnce() throws Exception {
            OrderResolutionAudit audit = new OrderResolutionAudit(OrderResolutionAudit.CAPACITY, () -> 100L);
            ProfileKey profile = new ProfileKey(UUID.randomUUID(), "TestProfile");
            Order order = sampleOrder(100L);
            BazaarDataOrigin.OrderPlaced origin = new BazaarDataOrigin.OrderPlaced(100L);

            Path modConfigDir = tempConfigDir.resolve(BazaarUtils.MOD_ID);

            OrderResolutionAudit.runWith(audit, () -> {
                try (MockedStatic<BazaarUtilsEnvironment> env = Mockito.mockStatic(BazaarUtilsEnvironment.class)) {
                    env.when(BazaarUtilsEnvironment::modConfigDir).thenReturn(modConfigDir);
                    env.when(BazaarUtilsEnvironment::modConfigDirOrTemp).thenReturn(modConfigDir);
                    OrderResolutionAudit.Batch batch = OrderResolutionAudit.newBatch();
                    batch.record(profile, OrderSettlementTest.class, "Placed 64x", "request", order);

                    OrderSettlement.commit(profile, List.of(), origin, orders -> orders);
                    batch.flush();
                    batch.flush();
                    assertEquals(List.of(), UserOrdersStorage.orders(profile));
                }
            });

            assertEquals(1, audit.recentEntries().size());
            OrderResolutionAudit.Entry recorded = audit.recentEntries().getFirst();
            assertEquals(100L, recorded.timestampMs());
            assertEquals("Placed 64x", recorded.summary());
            assertEquals(order, recorded.order());
        }

        private static Order sampleOrder(long timestampMs) {
            return new Order(
                    UUID.randomUUID(),
                    "ENCHANTED_DIAMOND",
                    TransactionType.Side.BUY,
                    PriceInfo.exact(1000.0),
                    64,
                    OrderProgress.exact(0, 0),
                    new OrderSlotPosition.OffScreen(0),
                    OrderStatus.Set.INSTANCE,
                    timestampMs,
                    timestampMs,
                    OrderAttribution.Self.INSTANCE,
                    Optional.empty());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static Order truncatedOrder(String productId, TransactionType.Side side, double price, long placedAt) {
        return OrderFixtures.order(productId, side)
                .price(price)
                .amount(10_000)
                .fill(UnitCount.fromItemWire(1_400, "1.4k"))
                .status(new OrderStatus.Partial(placedAt, placedAt + 100L))
                .placedAt(placedAt)
                .lastUpdatedAt(placedAt + 100L)
                .build();
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private abstract static class SettlementFixtureBase {
        @org.junit.jupiter.api.Order(1)
        @RegisterExtension
        final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

        @org.junit.jupiter.api.Order(2)
        @RegisterExtension
        final TestEventBusFixture eventBus = TestEventBusFixture.extension();

        @RegisterExtension
        final BazaarDataRegistryFixture registry = BazaarDataRegistryFixture.extension();

        @RegisterExtension
        final OrderResolutionAuditFixture audit = OrderResolutionAuditFixture.extension(() -> 1_000_000_000L);

        @RegisterExtension
        final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();
    }
}
