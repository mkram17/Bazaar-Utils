package com.github.mkram17.bazaarutils.data.bazaar;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("BazaarDataOrigin")
class BazaarDataOriginTest {
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Supersession precedence")
    class SupersessionPrecedence {
        @ParameterizedTest(name = "{0}")
        @MethodSource("outrankCases")
        @DisplayName("outranks enforces lag grace windows and chronology")
        void outranksFollowsLagAndChronologyRules(OutrankCase testCase) {
            assertEquals(testCase.expected(), testCase.candidate().outranks(testCase.existing()));
        }

        Stream<OutrankCase> outrankCases() {
            long baseTs = 1_000L;
            return Stream.of(
                    // ApiSnapshot against UserPositionEvent (300ms HTTP poll flight grace)
                    OutrankCase.doesNotOutrank("API poll at 299ms cannot override OrderPlaced",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 299L), new BazaarDataOrigin.OrderPlaced(baseTs)),
                    OutrankCase.outranks("API poll at 300ms overrides OrderPlaced",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 300L), new BazaarDataOrigin.OrderPlaced(baseTs)),
                    OutrankCase.doesNotOutrank("API poll at 299ms cannot override OrderFilled",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 299L), new BazaarDataOrigin.OrderFilled(baseTs)),
                    OutrankCase.outranks("API poll at 300ms overrides OrderCancelled",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 300L), new BazaarDataOrigin.OrderCancelled(baseTs)),
                    OutrankCase.doesNotOutrank("API poll at 299ms cannot override OrdersScreen",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 299L), new BazaarDataOrigin.OrdersScreen(baseTs, "s1")),
                    OutrankCase.outranks("API poll at 300ms overrides OrderExpired",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 300L), new BazaarDataOrigin.OrderExpired(baseTs)),
                    OutrankCase.doesNotOutrank("Older API poll cannot override UserPositionEvent",
                            new BazaarDataOrigin.ApiSnapshot(baseTs - 1L), new BazaarDataOrigin.InstantDeal(baseTs)),

                    // ApiSnapshot against Snapshot
                    OutrankCase.doesNotOutrank("Older API poll cannot override API poll",
                            new BazaarDataOrigin.ApiSnapshot(baseTs - 1L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.outranks("Same-ts API poll refreshes API poll",
                            new BazaarDataOrigin.ApiSnapshot(baseTs), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.outranks("Fresher API poll overrides API poll",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 1L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.outranks("Same-ts API poll upgrades PageSummary",
                            new BazaarDataOrigin.ApiSnapshot(baseTs), new BazaarDataOrigin.PageSummary(baseTs)),
                    OutrankCase.doesNotOutrank("Older API poll cannot override PageSummary",
                            new BazaarDataOrigin.ApiSnapshot(baseTs - 1L), new BazaarDataOrigin.PageSummary(baseTs)),

                    // PageSummary against Snapshot and UserPositionEvent (2,500ms server-cache grace)
                    OutrankCase.outranks("Same-ts PageSummary refreshes PageSummary",
                            new BazaarDataOrigin.PageSummary(baseTs), new BazaarDataOrigin.PageSummary(baseTs)),
                    OutrankCase.doesNotOutrank("Older PageSummary cannot override PageSummary",
                            new BazaarDataOrigin.PageSummary(baseTs - 1L), new BazaarDataOrigin.PageSummary(baseTs)),
                    OutrankCase.doesNotOutrank("PageSummary at 2499ms cannot override ApiSnapshot",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_499L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.outranks("PageSummary at 2500ms overrides ApiSnapshot",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_500L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.doesNotOutrank("PageSummary at 2499ms cannot override OrderPlaced",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_499L), new BazaarDataOrigin.OrderPlaced(baseTs)),
                    OutrankCase.outranks("PageSummary at 2500ms overrides OrderPlaced",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_500L), new BazaarDataOrigin.OrderPlaced(baseTs)),

                    // UserPositionEvent stacks on equal timestamp and rejects older replays
                    OutrankCase.doesNotOutrank("UserPositionEvent rejects older UserPositionEvent",
                            new BazaarDataOrigin.OrderFilled(baseTs - 1L), new BazaarDataOrigin.OrderPlaced(baseTs)),
                    OutrankCase.outranks("UserPositionEvent stacks on equal-ts UserPositionEvent",
                            new BazaarDataOrigin.OrderFilled(baseTs), new BazaarDataOrigin.OrderPlaced(baseTs)),
                    OutrankCase.outranks("UserPositionEvent overrides equal-ts ApiSnapshot",
                            new BazaarDataOrigin.OrderClaimed(baseTs), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    OutrankCase.outranks("UserPositionEvent overrides equal-ts PageSummary",
                            new BazaarDataOrigin.OrderFlipped(baseTs), new BazaarDataOrigin.PageSummary(baseTs))
            );
        }

        record OutrankCase(String label, BazaarDataOrigin candidate, BazaarDataOrigin existing, boolean expected) {
            @Override public String toString() { return label; }

            static OutrankCase outranks(String label, BazaarDataOrigin candidate, BazaarDataOrigin existing) {
                return new OutrankCase(label, candidate, existing, true);
            }

            static OutrankCase doesNotOutrank(String label, BazaarDataOrigin candidate, BazaarDataOrigin existing) {
                return new OutrankCase(label, candidate, existing, false);
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Exhaustive depth boundaries")
    class ExhaustiveDepthBoundaries {
        // Tests data/game-observed variants:
        // - That when we're handling a Page Summary, we only operate/predicate on the maximum of top seven levels shown;
        // - That when we're handling a Api Snapshot, we only operate/predicate on the maximum of thirty-seven levels it reports on.
        @ParameterizedTest(name = "{0} with {1} levels -> exhaustive={2}")
        @CsvSource(delimiter = '|', value = {
                "PAGE | 0  | true",
                "PAGE | 6  | true",
                "PAGE | 7  | false",
                "PAGE | 8  | false",
                "API  | 0  | true",
                "API  | 29 | true",
                "API  | 30 | false",
                "API  | 31 | false"
        })
        @DisplayName("isExhaustive matches Hypixel page and API depth caps")
        void isExhaustiveMatchesHypixelDepthCaps(String kind, int reportedCount, boolean expected) {
            BazaarDataOrigin.Snapshot snapshot = kind.equals("PAGE")
                    ? new BazaarDataOrigin.PageSummary(1_000L)
                    : new BazaarDataOrigin.ApiSnapshot(1_000L);

            assertEquals(expected, snapshot.isExhaustive(reportedCount));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Snapshot advancement")
    class SnapshotAdvancement {
        @ParameterizedTest(name = "{0}")
        @MethodSource("advanceCases")
        @DisplayName("canAdvance requires freshness or authority upgrade")
        void snapshotCanAdvanceRequiresFreshnessOrAuthorityUpgrade(AdvanceCase testCase) {
            assertEquals(testCase.expected(), testCase.incoming().canAdvance(testCase.existing()));
        }

        Stream<AdvanceCase> advanceCases() {
            long baseTs = 1_000L;
            return Stream.of(
                    AdvanceCase.advances("Same-ts API upgrades PageSummary",
                            new BazaarDataOrigin.ApiSnapshot(baseTs), new BazaarDataOrigin.PageSummary(baseTs)),
                    AdvanceCase.doesNotAdvance("Same-ts API does not advance API",
                            new BazaarDataOrigin.ApiSnapshot(baseTs), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    AdvanceCase.advances("Fresher API advances API",
                            new BazaarDataOrigin.ApiSnapshot(baseTs + 1L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    AdvanceCase.doesNotAdvance("Same-ts PageSummary does not advance PageSummary",
                            new BazaarDataOrigin.PageSummary(baseTs), new BazaarDataOrigin.PageSummary(baseTs)),
                    AdvanceCase.advances("Fresher PageSummary advances PageSummary",
                            new BazaarDataOrigin.PageSummary(baseTs + 1L), new BazaarDataOrigin.PageSummary(baseTs)),
                    AdvanceCase.doesNotAdvance("PageSummary inside 2500ms cache grace cannot advance API",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_499L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    AdvanceCase.advances("PageSummary at 2500ms cache grace advances API",
                            new BazaarDataOrigin.PageSummary(baseTs + 2_500L), new BazaarDataOrigin.ApiSnapshot(baseTs)),
                    AdvanceCase.doesNotAdvance("Older API cannot advance PageSummary",
                            new BazaarDataOrigin.ApiSnapshot(baseTs - 1L), new BazaarDataOrigin.PageSummary(baseTs))
            );
        }

        record AdvanceCase(
                String label,
                BazaarDataOrigin.Snapshot incoming,
                BazaarDataOrigin.Snapshot existing,
                boolean expected
        ) {
            @Override public String toString() { return label; }

            static AdvanceCase advances(String label, BazaarDataOrigin.Snapshot incoming, BazaarDataOrigin.Snapshot existing) {
                return new AdvanceCase(label, incoming, existing, true);
            }

            static AdvanceCase doesNotAdvance(String label, BazaarDataOrigin.Snapshot incoming, BazaarDataOrigin.Snapshot existing) {
                return new AdvanceCase(label, incoming, existing, false);
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Source labels")
    class SourceLabels {
        @Test
        @DisplayName("includes screen tag for OrdersScreen origins")
        void ordersScreenIncludesScreenTag() {
            var screen = new BazaarDataOrigin.OrdersScreen(1_000L, "s1");

            assertEquals("OrdersScreen:s1", screen.sourceLabel());
            assertEquals("Foo(s1)", screen.sourceLabel(Foo.class));
        }

        @Test
        @DisplayName("omits screen tag for snapshot and non-screen position origins")
        void nonScreenOriginsOmitScreenTag() {
            var api = new BazaarDataOrigin.ApiSnapshot(1_000L);
            var placed = new BazaarDataOrigin.OrderPlaced(1_000L);

            assertEquals("ApiSnapshot", api.sourceLabel());
            assertEquals("Foo", api.sourceLabel(Foo.class));
            assertEquals("OrderPlaced", placed.sourceLabel());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    private static final class Foo {}
}
