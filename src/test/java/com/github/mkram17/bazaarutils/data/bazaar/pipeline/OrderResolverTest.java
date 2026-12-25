package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.data.OrderRequestAPI;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.testsupport.FabricRuntimeFixture;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.RequestFixtures;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.pipeline.OrderRequestBufferFixture;
import com.github.mkram17.bazaarutils.testsupport.data.stored.InMemoryOrderStore;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.*;

@Tag("integration")
@Tag("headless-runtime")
@DisplayName("OrderResolver")
class OrderResolverTest {
    private static final long NOW_MS = 1_000_000_000L;
    private static final ProfileKey PROFILE = RequestFixtures.profile("MainProfile");

    @Order(1)
    @RegisterExtension
    final FabricRuntimeFixture runtime = FabricRuntimeFixture.extension();

    @Order(2)
    @RegisterExtension
    final InMemoryOrderStore orderStore = InMemoryOrderStore.extension();

    @Order(3)
    @RegisterExtension
    final OrderRequestBufferFixture outbox = OrderRequestBufferFixture.extension(() -> NOW_MS, orderStore);

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Target resolution")
    class TargetResolution {
        @Test
        @DisplayName("pending hit resolves exact target with REQUEST path")
        void pendingHitResolvesExactTargetWithRequestPath() {
            var target = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, target);
            var req = RequestFixtures.claim(target).projected(100).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, req));

            var origin = new BazaarDataOrigin.OrderClaimed(NOW_MS);
            var result = OrderResolver.resolveTarget(
                    PROFILE,
                    orderStore.orders(PROFILE),
                    OrderRequest.Claim.class,
                    request -> request.matches("MITHRIL", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100),
                    Optional::empty,
                    origin,
                    SourceA.class);

            var resolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, result);
            assertEquals(target, resolved.value());
            assertEquals(req.id(), resolved.requestId());
            assertEquals(OrderResolver.Resolution.Path.REQUEST, resolved.path());
            assertEquals(req, resolved.request());
            assertEquals(1, resolved.candidateCount());
            assertFalse(resolved.isAmbiguous());
        }

        @Test
        @DisplayName("pending stale target with non-empty fallback yields STALE_REQUEST_FALLBACK and ambiguity count")
        void pendingStaleTargetWithFallbackYieldsStaleRequestFallbackAndAmbiguityCount() {
            var staleTarget = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, staleTarget);
            var req = RequestFixtures.claim(staleTarget).projected(100).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, req));

            // Target replaced in storage by two matching candidates
            var replacement1 = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(300L).filledAt(400L).build();
            var replacement2 = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(350L).filledAt(450L).build();
            var storage = List.of(replacement1, replacement2);

            var origin = new BazaarDataOrigin.OrderClaimed(NOW_MS);
            var result = OrderResolver.resolveTarget(
                    PROFILE,
                    storage,
                    OrderRequest.Claim.class,
                    request -> request.matches("MITHRIL", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100),
                    () -> Optional.of(new OrderMatcher.Match(replacement1, 2)),
                    origin,
                    SourceA.class);

            var resolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, result);
            assertEquals(replacement1, resolved.value());
            assertEquals(req.id(), resolved.requestId());
            assertEquals(OrderResolver.Resolution.Path.STALE_REQUEST_FALLBACK, resolved.path());
            assertEquals(2, resolved.candidateCount());
            assertTrue(resolved.isAmbiguous());
        }

        @Test
        @DisplayName("pending stale target with empty fallback discards request and returns STALE_REQUEST_NO_FALLBACK")
        void pendingStaleTargetWithoutFallbackDiscardsRequestAndReturnsStaleRequestNoFallback() {
            var staleTarget = OrderFixtures.buyOrder("MITHRIL", 10.0, 100, 100L);
            orderStore.seed(PROFILE, staleTarget);
            var req = RequestFixtures.cancelReq(staleTarget, NOW_MS);
            assertTrue(outbox.submit(PROFILE, req));

            var origin = new BazaarDataOrigin.OrderCancelled(NOW_MS);
            var result = OrderResolver.resolveTarget(
                    PROFILE,
                    List.of(),
                    OrderRequest.Cancel.class,
                    request -> request.target().id().equals(staleTarget.id()),
                    Optional::empty,
                    origin,
                    SourceA.class);

            var skipped = assertInstanceOf(OrderResolver.Resolution.Skipped.class, result);
            assertEquals(OrderResolver.Resolution.SkipReason.STALE_REQUEST_NO_FALLBACK, skipped.reason());
            assertEquals(req, skipped.discardedRequest());
            assertTrue(outbox.buffer().pending(PROFILE).isEmpty());
            var outcomes = outbox.buffer().outcomes();
            assertEquals(1, outcomes.size());
            assertInstanceOf(OrderRequestBuffer.OutcomeKind.Discarded.class, outcomes.getFirst().kind());
        }

        @Test
        @DisplayName("reconciled tombstone from another source yields AlreadyReconciled")
        void reconciledTombstoneFromAnotherSourceYieldsAlreadyReconciled() {
            var target = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, target);
            var req = RequestFixtures.claim(target).projected(100).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, req));

            var originA = new BazaarDataOrigin.OrdersScreen(NOW_MS, "scr");
            OrderRequestAPI.reconcile(PROFILE, req.id(), originA, SourceA.class);

            var originB = new BazaarDataOrigin.OrderClaimed(NOW_MS + 50L);
            var result = OrderResolver.resolveTarget(
                    PROFILE,
                    orderStore.orders(PROFILE),
                    OrderRequest.Claim.class,
                    request -> request.matches("MITHRIL", TransactionType.BUY_ORDER, PriceInfo.exact(10.0), 100),
                    Optional::empty,
                    originB,
                    SourceB.class);

            var reconciled = assertInstanceOf(OrderResolver.Resolution.AlreadyReconciled.class, result);
            assertEquals(SourceA.class, reconciled.bySource());
        }

        @Test
        @DisplayName("None lookup uses fallback matcher or returns NO_CANDIDATE")
        void noneLookupUsesFallbackOrReturnsNoCandidate() {
            var candidate = OrderFixtures.buyOrder("MITHRIL", 10.0, 100, 100L);
            var origin = new BazaarDataOrigin.OrderCancelled(NOW_MS);

            var hit = OrderResolver.resolveTarget(
                    PROFILE,
                    List.of(candidate),
                    OrderRequest.Cancel.class,
                    request -> true,
                    () -> Optional.of(new OrderMatcher.Match(candidate, 1)),
                    origin,
                    SourceA.class);
            var resolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, hit);
            assertEquals(OrderResolver.Resolution.Path.FALLBACK, resolved.path());
            assertNull(resolved.requestId());
            assertNull(resolved.request());
            assertEquals(candidate, resolved.value());

            var miss = OrderResolver.resolveTarget(
                    PROFILE,
                    List.of(),
                    OrderRequest.Cancel.class,
                    request -> true,
                    Optional::empty,
                    origin,
                    SourceA.class);
            var skipped = assertInstanceOf(OrderResolver.Resolution.Skipped.class, miss);
            assertEquals(OrderResolver.Resolution.SkipReason.NO_CANDIDATE, skipped.reason());
            assertNull(skipped.discardedRequest());
        }
    }

    @Nested
    @DisplayName("Flip resolution")
    class FlipResolution {
        @Test
        @DisplayName("REQUEST path uses flipReq.validSellPrice() and sibling sees AlreadyReconciled")
        void resolveFlipUsesRequestValidSellPriceAndSiblingSeesAlreadyReconciled() {
            var buy = OrderFixtures.buy("FIG_LOG").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, buy);
            var flipReq = RequestFixtures.flip(buy).price(15.0).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, flipReq));

            var origin = new BazaarDataOrigin.OrderFlipped(NOW_MS);
            var reqRes = OrderResolver.resolveFlip(
                    PROFILE, orderStore.orders(PROFILE), "FIG_LOG", 100, 500.0, origin, SourceA.class);
            var resolvedReq = assertInstanceOf(OrderResolver.Resolution.Resolved.class, reqRes);
            assertEquals(OrderResolver.Resolution.Path.REQUEST, resolvedReq.path());
            var flipTarget = assertInstanceOf(OrderResolver.FlipTarget.class, resolvedReq.value());
            assertEquals(buy, flipTarget.buyOrder());
            assertEquals(PriceInfo.exact(15.0), flipTarget.sellPrice());

            // Reconciled tombstone consumed by SourceB
            OrderRequestAPI.reconcile(PROFILE, flipReq.id(), origin, SourceA.class);
            var already = OrderResolver.resolveFlip(
                    PROFILE, orderStore.orders(PROFILE), "FIG_LOG", 100, 500.0, origin, SourceB.class);
            assertEquals(SourceA.class, assertInstanceOf(OrderResolver.Resolution.AlreadyReconciled.class, already).bySource());
        }

        @Test
        @DisplayName("STALE_REQUEST_FALLBACK handles legitimate same-size UUID replacement")
        void resolveFlipHandlesStaleSameSizeReplacementFallback() {
            var originalBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(200).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, originalBuy);
            var flipReq = RequestFixtures.flip(originalBuy).price(14.5).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, flipReq));
            var resynthesizedSameSize = OrderFixtures.buy("MITHRIL").price(10.0).amount(200).placedAt(100L).filledAt(200L).build();

            var origin = new BazaarDataOrigin.OrderFlipped(NOW_MS);
            var staleFallbackRes = OrderResolver.resolveFlip(
                    PROFILE, List.of(resynthesizedSameSize), "MITHRIL", 200, 900.0, origin, SourceA.class);
            var staleResolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, staleFallbackRes);
            assertEquals(OrderResolver.Resolution.Path.STALE_REQUEST_FALLBACK, staleResolved.path());
            var staleTarget = assertInstanceOf(OrderResolver.FlipTarget.class, staleResolved.value());
            assertEquals(resynthesizedSameSize, staleTarget.buyOrder());
            assertEquals(PriceInfo.exact(14.5), staleTarget.sellPrice());
        }

        @Test
        @DisplayName("STALE_REQUEST_NO_FALLBACK discards orphaned flip request")
        void resolveFlipDiscardsOrphanedRequestWhenNoFallbackExists() {
            var doomedBuy = OrderFixtures.buy("ENCHANTED_COAL").price(10.0).amount(50).placedAt(100L).filledAt(200L).build();
            orderStore.seed(PROFILE, doomedBuy);
            var flipReq = RequestFixtures.flip(doomedBuy).price(12.0).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, flipReq));

            var origin = new BazaarDataOrigin.OrderFlipped(NOW_MS);
            var noFallback = OrderResolver.resolveFlip(
                    PROFILE, List.of(), "ENCHANTED_COAL", 50, 100.0, origin, SourceA.class);
            assertEquals(OrderResolver.Resolution.SkipReason.STALE_REQUEST_NO_FALLBACK,
                    assertInstanceOf(OrderResolver.Resolution.Skipped.class, noFallback).reason());
        }

        @Test
        @DisplayName("FALLBACK path inverts profit when buy price is known and yields Unknown otherwise")
        void resolveFlipFallbackInvertsProfitOrReturnsUnknownForUnknownBuyPrice() {
            var origin = new BazaarDataOrigin.OrderFlipped(NOW_MS);
            var fallbackBuy = OrderFixtures.buy("BOOSTER_COOKIE").price(100.0).amount(20).placedAt(100L).filledAt(200L).build();
            var fallbackRes = OrderResolver.resolveFlip(
                    PROFILE, List.of(fallbackBuy), "BOOSTER_COOKIE", 20, 400.0, origin, SourceA.class);
            var fbResolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, fallbackRes);
            assertEquals(OrderResolver.Resolution.Path.FALLBACK, fbResolved.path());
            var fbTarget = assertInstanceOf(OrderResolver.FlipTarget.class, fbResolved.value());
            assertEquals(PriceInfo.exact(120.0), fbTarget.sellPrice());

            var unknownBuy = OrderFixtures.buy("ENCHANTED_MITHRIL").unknownPrice().unknownSlot().amount(20).placedAt(200L).filledAt(200L).build();
            var unknownRes = OrderResolver.resolveFlip(
                    PROFILE, List.of(unknownBuy), "ENCHANTED_MITHRIL", 20, 400.0, origin, SourceA.class);
            var unknownTarget = assertInstanceOf(OrderResolver.FlipTarget.class,
                    assertInstanceOf(OrderResolver.Resolution.Resolved.class, unknownRes).value());
            assertInstanceOf(PriceInfo.Unknown.class, unknownTarget.sellPrice());
        }
    }

    @Nested
    @DisplayName("Stale flip sibling characterization")
    class StaleFlipSiblingCharacterization {
        /**
         * Characterization test: when a pending Flip request's target UUID disappears from storage
         * while an unrelated larger filled sibling (`unclaimedFilled > flipVolume`) exists,
         * `OrderMatcher.matchFlip`'s `>=` coverage check currently causes `STALE_REQUEST_FALLBACK`
         * to pair that unrelated larger sibling with the stale request's sell price.
         * Recorded here as current behavior without endorsing wrong-order mutation.
         */
        @Test
        @DisplayName("pairs unrelated larger sibling with stale flip request sell price")
        void characterizesStaleFlipFallbackPairingWithUnrelatedLargerSibling() {
            var targetBuy = OrderFixtures.buy("MITHRIL").price(10.0).amount(100).placedAt(100L).filledAt(200L).build();
            var unrelatedLargerSibling = OrderFixtures.buy("MITHRIL").price(11.0).amount(500).placedAt(150L).filledAt(250L).build();
            orderStore.seed(PROFILE, targetBuy, unrelatedLargerSibling);
            var flipReq = RequestFixtures.flip(targetBuy).price(14.0).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, flipReq));

            var origin = new BazaarDataOrigin.OrderFlipped(NOW_MS);
            var result = OrderResolver.resolveFlip(
                    PROFILE,
                    List.of(unrelatedLargerSibling),
                    "MITHRIL",
                    100,
                    400.0,
                    origin,
                    SourceA.class);

            var resolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, result);
            assertEquals(OrderResolver.Resolution.Path.STALE_REQUEST_FALLBACK, resolved.path());
            var paired = assertInstanceOf(OrderResolver.FlipTarget.class, resolved.value());
            assertEquals(unrelatedLargerSibling, paired.buyOrder());
            assertEquals(PriceInfo.exact(14.0), paired.sellPrice());
        }
    }

    @Nested
    @DisplayName("Placement resolution")
    class PlacementResolution {
        @Test
        @DisplayName("resolvePlacement handles REQUEST, AlreadyReconciled, FALLBACK hit, and NO_CANDIDATE")
        void resolvePlacementHandlesRequestAlreadyReconciledAndFallback() {
            var placeReq = RequestFixtures.place("MITHRIL").name("Mithril").buy().price(12.5).volume(100).at(NOW_MS).build();
            assertTrue(outbox.submit(PROFILE, placeReq));

            var originA = new BazaarDataOrigin.OrderPlaced(NOW_MS);
            var result = OrderResolver.resolvePlacement(
                    PROFILE, "MITHRIL", TransactionType.BUY_ORDER, 100, Optional::empty, originA, SourceA.class);
            var resolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, result);
            assertEquals(OrderResolver.Resolution.Path.REQUEST, resolved.path());
            assertEquals(PriceInfo.exact(12.5), resolved.value());
            assertEquals(placeReq.id(), resolved.requestId());

            OrderRequestAPI.reconcile(PROFILE, placeReq.id(), originA, SourceA.class);
            var already = OrderResolver.resolvePlacement(
                    PROFILE, "MITHRIL", TransactionType.BUY_ORDER, 100, Optional::empty, originA, SourceB.class);
            assertEquals(SourceA.class, assertInstanceOf(OrderResolver.Resolution.AlreadyReconciled.class, already).bySource());

            var fallbackHit = OrderResolver.resolvePlacement(
                    PROFILE, "FIG_LOG", TransactionType.BUY_ORDER, 50,
                    () -> Optional.of(PriceInfo.exact(3.2)), originA, SourceA.class);
            var fbResolved = assertInstanceOf(OrderResolver.Resolution.Resolved.class, fallbackHit);
            assertEquals(OrderResolver.Resolution.Path.FALLBACK, fbResolved.path());
            assertEquals(PriceInfo.exact(3.2), fbResolved.value());

            var fallbackMiss = OrderResolver.resolvePlacement(
                    PROFILE, "FIG_LOG", TransactionType.BUY_ORDER, 50,
                    Optional::empty, originA, SourceA.class);
            assertEquals(OrderResolver.Resolution.SkipReason.NO_CANDIDATE,
                    assertInstanceOf(OrderResolver.Resolution.Skipped.class, fallbackMiss).reason());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class SourceA {}

    private static final class SourceB {}
}
