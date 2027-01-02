package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;

import com.google.gson.JsonElement;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("OrderProgress")
class OrderProgressTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Invariants, factories, and derived quantities")
    class InvariantsFactoriesAndDerived {
        @Test
        @DisplayName("enforces claimed <= filled and normalizes predictedFill <= filled.amount() to zero")
        void enforcesConstructorInvariants() {
            assertThrows(IllegalArgumentException.class,
                    () -> new OrderProgress(UnitCount.exact(10), UnitCount.exact(11), 0));

            OrderProgress normalized = new OrderProgress(UnitCount.exact(50), UnitCount.exact(10), 50);
            assertEquals(0, normalized.predictedFill());
            assertTrue(normalized.isConfirmed());
            assertFalse(normalized.isPredicted());

            OrderProgress belowBase = new OrderProgress(UnitCount.exact(50), UnitCount.exact(10), 30);
            assertEquals(0, belowBase.predictedFill());
        }

        @Test
        @DisplayName("returns EMPTY singleton for zero or non-positive factory inputs")
        void emptyAndFactorySingletons() {
            assertSame(OrderProgress.EMPTY, OrderProgress.exact(0, 0));
            assertSame(OrderProgress.EMPTY, OrderProgress.predicted(0));
            assertSame(OrderProgress.EMPTY, OrderProgress.predicted(-5));
        }

        @Test
        @DisplayName("derives effective fill, delta, and unclaimed counts for predicted progress")
        void predictedProgressDerivedValues() {
            OrderProgress pred = OrderProgress.predicted(60);
            assertTrue(pred.isPredicted());
            assertFalse(pred.isConfirmed());
            assertEquals(UnitCount.exact(60), pred.effectiveFill());
            assertEquals(60, pred.filledAmount());
            assertEquals(0, pred.confirmedFilledAmount());
            assertEquals(0, pred.claimedAmount());
            assertEquals(60, pred.unconfirmedDelta());
            assertFalse(pred.isFillExact());
            assertTrue(pred.isClaimedExact());
            assertEquals(UnitCount.exact(40), pred.unfilled(100));
            assertEquals(UnitCount.ZERO, pred.confirmedUnclaimed());
            assertEquals(UnitCount.exact(60), pred.predictedUnclaimed());
            assertFalse(pred.hasUnclaimedFill());
            assertTrue(pred.isFullyClaimed());
            assertEquals("60?(base=0)", pred.describe());
        }

        @Test
        @DisplayName("preserves X - X = 0 identity for equal truncated filled and claimed")
        void equalTruncatedFilledAndClaimedYieldZeroUnclaimed() {
            UnitCount trunc = UnitCount.fromItemWire(1_400, "1.4k");
            OrderProgress fullyClaimedTrunc = new OrderProgress(trunc, trunc, 0);
            assertEquals(UnitCount.ZERO, fullyClaimedTrunc.confirmedUnclaimed());
            assertFalse(fullyClaimedTrunc.hasUnclaimedFill());
            assertTrue(fullyClaimedTrunc.isFullyClaimed());
            assertEquals("1400~", fullyClaimedTrunc.describe());
        }

        @Test
        @DisplayName("constructs progress from screen readings and checks advancement guard")
        void fromScreenAndAdvancementGuard() {
            OrderProgress fromScreen = OrderProgress.fromScreen(UnitCount.exact(80), UnitCount.exact(20), 100);
            assertEquals(OrderProgress.exact(80, 60), fromScreen);
            assertEquals(UnitCount.exact(20), fromScreen.confirmedUnclaimed());
            assertEquals(UnitCount.exact(20), fromScreen.predictedUnclaimed());
            assertTrue(fromScreen.hasUnclaimedFill());
            assertFalse(fromScreen.isFullyClaimed());

            assertTrue(fromScreen.canAdvanceTo(UnitCount.exact(80)));
            assertFalse(fromScreen.canAdvanceTo(UnitCount.exact(79)));
        }
    }

    @Nested
    @DisplayName("Screen reconciliation")
    class ScreenReconciliation {
        @ParameterizedTest(name = "{0}")
        @MethodSource("reconcileScreenCases")
        @DisplayName("reconciles fill, claim, and prediction against screen observations")
        void reconcilesAgainstScreen(ReconcileCase testCase) {
            assertEquals(testCase.expected(), testCase.initial().reconcileScreen(
                    testCase.observedFill(), testCase.observedClaimable(), testCase.capacity(),
                    testCase.freezeClaim(), testCase.allowDownwardCorrection()));
        }

        static Stream<ReconcileCase> reconcileScreenCases() {
            UnitCount trunc1400 = UnitCount.fromItemWire(1_400, "1.4k");
            return Stream.of(
                    ReconcileCase.frozenClaim("exact confirmed fill never regresses on lower observation",
                            OrderProgress.exact(500, 0), UnitCount.exact(400), UnitCount.exact(400), 1_000,
                            OrderProgress.exact(500, 0)),
                    ReconcileCase.reconcile("over-estimated fill corrects downward to exact screen reading",
                            new OrderProgress(UnitCount.exact(200), UnitCount.ZERO, 600),
                            UnitCount.exact(350), UnitCount.exact(350), 1_000,
                            OrderProgress.exact(350, 0)),
                    ReconcileCase.reconcile("prediction retained when truncated screen bounds contain predictedFill",
                            new OrderProgress(UnitCount.exact(1_000), UnitCount.ZERO, 1_440),
                            trunc1400, trunc1400, 2_000,
                            new OrderProgress(trunc1400, UnitCount.ZERO, 1_440)),
                    ReconcileCase.reconcile("prediction cleared when screen bounds do not contain predictedFill",
                            new OrderProgress(UnitCount.exact(1_000), UnitCount.ZERO, 1_600),
                            trunc1400, trunc1400, 2_000,
                            new OrderProgress(trunc1400, UnitCount.ZERO, 0)),
                    ReconcileCase.reconcile("exact observation reaching capacity normalizes to exact capacity",
                            new OrderProgress(trunc1400, UnitCount.ZERO, 0),
                            UnitCount.exact(1_400), UnitCount.exact(1_400), 1_400,
                            OrderProgress.exact(1_400, 0)),
                    ReconcileCase.frozenClaim("freezeClaim preserves stored claimed even when claimable is zero",
                            OrderProgress.exact(500, 200), UnitCount.exact(600), UnitCount.ZERO, 1_000,
                            OrderProgress.exact(600, 200)),
                    ReconcileCase.reconcile("zero claimable on exact fill advances claimed to confirmed fill",
                            OrderProgress.exact(500, 300), UnitCount.exact(500), UnitCount.ZERO, 1_000,
                            OrderProgress.exact(500, 500)),
                    ReconcileCase.reconcile("zero claimable narrows overlapping truncated fill to exact claimed",
                            new OrderProgress(trunc1400, UnitCount.exact(1_380), 0),
                            trunc1400, UnitCount.ZERO, 2_000,
                            OrderProgress.exact(1_380, 1_380)),
                    ReconcileCase.reconcile("zero claimable advances claimed to truncated fill when disjoint",
                            new OrderProgress(trunc1400, UnitCount.exact(900), 0),
                            trunc1400, UnitCount.ZERO, 2_000,
                            new OrderProgress(trunc1400, trunc1400, 0)),
                    ReconcileCase.reconcile("exact reading respects allowDownwardCorrection=false",
                            OrderProgress.exact(600, 500), UnitCount.exact(600), UnitCount.exact(200), 1_000,
                            OrderProgress.exact(600, 500)),
                    ReconcileCase.allowDownward("exact reading lowers claimed when allowDownwardCorrection=true",
                            OrderProgress.exact(600, 500), UnitCount.exact(600), UnitCount.exact(200), 1_000,
                            OrderProgress.exact(600, 400))
            );
        }

        record ReconcileCase(
                String label,
                OrderProgress initial,
                UnitCount observedFill,
                UnitCount observedClaimable,
                int capacity,
                boolean freezeClaim,
                boolean allowDownwardCorrection,
                OrderProgress expected
        ) {
            @Override public String toString() { return label; }

            static ReconcileCase reconcile(
                    String label,
                    OrderProgress initial,
                    UnitCount observedFill,
                    UnitCount observedClaimable,
                    int capacity,
                    OrderProgress expected
            ) {
                return new ReconcileCase(label, initial, observedFill, observedClaimable, capacity, false, false, expected);
            }

            static ReconcileCase frozenClaim(
                    String label,
                    OrderProgress initial,
                    UnitCount observedFill,
                    UnitCount observedClaimable,
                    int capacity,
                    OrderProgress expected
            ) {
                return new ReconcileCase(label, initial, observedFill, observedClaimable, capacity, true, false, expected);
            }

            static ReconcileCase allowDownward(
                    String label,
                    OrderProgress initial,
                    UnitCount observedFill,
                    UnitCount observedClaimable,
                    int capacity,
                    OrderProgress expected
            ) {
                return new ReconcileCase(label, initial, observedFill, observedClaimable, capacity, false, true, expected);
            }
        }
    }

    @Nested
    @DisplayName("Chat fill, chat claim, and prediction transitions")
    class ChatTransitions {
        private final BazaarDataOrigin.OrderClaimed origin = new BazaarDataOrigin.OrderClaimed(5_000L);
        private final UnitCount trunc1400 = UnitCount.fromItemWire(1_400, "1.4k");

        @Test
        @DisplayName("confirmed delta above truncated window shifts band or collapses to exact on completion")
        void confirmedDeltaAboveTruncatedWindow() {
            OrderProgress base = new OrderProgress(trunc1400, UnitCount.ZERO, 0);

            OrderProgress shifted = base.withChatFill(72, 2_000);
            assertEquals(UnitCount.of(1_472, 1_422, 1_571), shifted.filled());

            OrderProgress cappedExact = base.withChatFill(72, 1_472);
            assertEquals(UnitCount.exact(1_472), cappedExact.filled());

            Order orderWithGap = OrderFixtures.withFill(
                    OrderFixtures.buyOrder("MITHRIL", 10.0, 2_000, 1_000L),
                    trunc1400,
                    new OrderStatus.Partial(1_000L, 2_000L));
            Order claimedWithGap = orderWithGap.withConfirmedFill(72, origin).withClaim(1_472, origin);
            assertEquals(OrderProgress.exact(1_472, 1_472), claimedWithGap.progress());
        }

        @Test
        @DisplayName("exact claim inside truncated fill band snaps filled to exact only when ClaimDrain.FULL")
        void snapsTruncatedFillWhenDrainedAll() {
            OrderProgress base = new OrderProgress(trunc1400, UnitCount.ZERO, 0);

            OrderProgress drained = base.withChatClaim(1_380, OrderProgress.ClaimDrain.FULL, 2_000);
            assertEquals(OrderProgress.exact(1_380, 1_380), drained);

            OrderProgress partial = base.withChatClaim(1_380, OrderProgress.ClaimDrain.PARTIAL, 2_000);
            assertEquals(trunc1400, partial.filled());
            assertEquals(UnitCount.exact(1_380), partial.claimed());
        }

        @Test
        @DisplayName("truncated claim reaching exact fill snaps claimed to exact only when ClaimDrain.FULL")
        void snapsTruncatedClaimWhenDrainedAll() {
            UnitCount truncClaimed = UnitCount.of(1_400, 1_350, 1_499);
            OrderProgress base = new OrderProgress(UnitCount.exact(1_450), truncClaimed, 0);

            OrderProgress drained = base.withChatClaim(50, OrderProgress.ClaimDrain.FULL, 2_000);
            assertEquals(OrderProgress.exact(1_450, 1_450), drained);

            OrderProgress partial = base.withChatClaim(50, OrderProgress.ClaimDrain.PARTIAL, 2_000);
            assertEquals(UnitCount.exact(1_450), partial.filled());
            assertEquals(UnitCount.of(1_450, 1_400, 1_549), partial.claimed());
            assertFalse(partial.isClaimedExact());
        }

        @Test
        @DisplayName("exact claim matching predictedFill collapses to exact; below upgrades baseline")
        void exactClaimInteractsWithPredictedFill() {
            OrderProgress estMatch = new OrderProgress(trunc1400, UnitCount.ZERO, 1_447);
            assertEquals(OrderProgress.exact(1_447, 1_447), estMatch.withChatClaim(1_447, OrderProgress.ClaimDrain.FULL, 2_000));

            OrderProgress estAbove = new OrderProgress(trunc1400, UnitCount.ZERO, 1_500);
            assertEquals(
                    new OrderProgress(UnitCount.exact(1_447), UnitCount.exact(1_447), 1_500),
                    estAbove.withChatClaim(1_447, OrderProgress.ClaimDrain.FULL, 2_000));
        }

        @Test
        @DisplayName("withPredictedFill and confirmPredicted manage speculative prediction overlay")
        void predictedFillAndConfirmTransitions() {
            OrderProgress base = OrderProgress.exact(20, 0);
            assertSame(base, base.withPredictedFill(0, 100));

            OrderProgress pred = base.withPredictedFill(30, 100);
            assertEquals(new OrderProgress(UnitCount.exact(20), UnitCount.ZERO, 50), pred);
            assertTrue(pred.isPredicted());

            OrderProgress capped = pred.withPredictedFill(80, 100);
            assertEquals(100, capped.predictedFill());

            OrderProgress confirmed = capped.confirmPredicted();
            assertEquals(OrderProgress.exact(100, 0), confirmed);
            assertSame(confirmed, confirmed.confirmPredicted());
        }
    }

    @Nested
    @DisplayName("Codec serialization")
    class CodecSerialization {
        @Test
        @DisplayName("round-trips exact, truncated, and predicted progress via JsonOps")
        void roundTripsOrderProgressCodec() {
            for (OrderProgress sample : new OrderProgress[]{
                    OrderProgress.EMPTY,
                    OrderProgress.exact(50, 25),
                    OrderProgress.predicted(40),
                    new OrderProgress(UnitCount.fromItemWire(1_400, "1.4k"), UnitCount.of(500, 450, 550), 1_500)
            }) {
                JsonElement encoded = OrderProgressCodec.CODEC.encodeStart(JsonOps.INSTANCE, sample).getOrThrow();
                OrderProgress decoded = OrderProgressCodec.CODEC.parse(JsonOps.INSTANCE, encoded).getOrThrow();
                assertEquals(sample, decoded);
            }
        }
    }

    @Nested
    @DisplayName("Predicted-only filled order invariants")
    class PredictedOnlyFilledInvariants {
        @Test
        @DisplayName("predicted-only filled order remains cancellable and is not finalized by zero-amount claim")
        void predictedFilledIsCancellableAndRequiresConfirmedFullClaim() {
            Order predictedFilled = OrderFixtures.buy("MITHRIL")
                    .price(10.0)
                    .amount(100)
                    .progress(OrderProgress.predicted(100))
                    .placedAt(1_000L)
                    .status(new OrderStatus.Filled(1_000L))
                    .build();

            assertTrue(predictedFilled.isCancellable());

            var origin = new BazaarDataOrigin.OrderClaimed(2_000L);
            Order zeroClaim = predictedFilled.withClaim(0, OrderProgress.ClaimDrain.FULL, origin);
            assertFalse(zeroClaim.isTerminal());
            assertEquals(0, zeroClaim.claimedAmount());

            var fullClaim = OrderRequest.Claim.composeFullClaim(predictedFilled, origin);
            assertTrue(fullClaim.after().isTerminal());
            assertEquals(OrderProgress.exact(100, 100), fullClaim.after().progress());
        }
    }
}
