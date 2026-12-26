package com.github.mkram17.bazaarutils.data.bazaar.book;

import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.testsupport.data.bazaar.BookFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.PriceType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Tag("unit")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisplayName("BookCoverage")
class BookCoverageTest {
    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Price membership and boundary validation")
    class PriceMembership {
        @ParameterizedTest(name = "{0} on {1} at {2} -> {3}")
        @CsvSource(delimiter = '|', value = {
                "NONE     | INSTABUY  | 100.0 | false",
                "NONE     | INSTASELL | 100.0 | false",
                "FULL     | INSTABUY  | 100.0 | true",
                "FULL     | INSTASELL | 100.0 | true",
                "THROUGH  | INSTABUY  | 99.9  | true",
                "THROUGH  | INSTABUY  | 100.0 | true",
                "THROUGH  | INSTABUY  | 100.1 | false",
                "THROUGH  | INSTASELL | 100.1 | true",
                "THROUGH  | INSTASELL | 100.0 | true",
                "THROUGH  | INSTASELL | 99.9  | false",
                "AHEAD_OF | INSTABUY  | 99.9  | true",
                "AHEAD_OF | INSTABUY  | 100.0 | false",
                "AHEAD_OF | INSTABUY  | 100.1 | false",
                "AHEAD_OF | INSTASELL | 100.1 | true",
                "AHEAD_OF | INSTASELL | 100.0 | false",
                "AHEAD_OF | INSTASELL | 99.9  | false"
        })
        @DisplayName("covers respects side ordering and boundary inclusivity")
        void coversRespectsSideOrderAndBoundaryInclusivity(
                String variant, PriceType type, double price, boolean expected
        ) {
            BookCoverage coverage = switch (variant) {
                case "NONE" -> BookCoverage.NONE;
                case "FULL" -> BookCoverage.FULL;
                case "THROUGH" -> new BookCoverage.Through(100.0);
                case "AHEAD_OF" -> new BookCoverage.AheadOf(100.0);
                default -> throw new IllegalArgumentException(variant);
            };

            assertEquals(expected, coverage.covers(type, price));
            assertEquals(variant.equals("FULL"), coverage.isExhaustive());
        }

        @ParameterizedTest(name = "{0}({1}) throws")
        @CsvSource(delimiter = '|', value = {
                "THROUGH  | -0.1",
                "THROUGH  | NaN",
                "AHEAD_OF | -1.0",
                "AHEAD_OF | Infinity"
        })
        @DisplayName("rejects negative, NaN, and infinite boundary prices")
        void rejectsInvalidBoundaries(String variant, double boundaryPrice) {
            assertThrows(IllegalArgumentException.class, () -> {
                switch (variant) {
                    case "THROUGH" -> new BookCoverage.Through(boundaryPrice);
                    case "AHEAD_OF" -> new BookCoverage.AheadOf(boundaryPrice);
                    default -> throw new AssertionError(variant);
                }
            });
        }

        @Test
        @DisplayName("allows zero boundary price")
        void allowsZeroBoundary() {
            assertDoesNotThrow(() -> new BookCoverage.Through(0.0));
            assertDoesNotThrow(() -> new BookCoverage.AheadOf(0.0));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Factory construction from reported levels")
    class FactoryFromLevels {
        @Test
        @DisplayName("derives FULL below 7 page levels and Through worst reported price at 7 levels")
        void pageSummaryDerivesFullOrThroughWorstPrice() {
            var pageOrigin = new BazaarDataOrigin.PageSummary(1_000L);

            var sixAsks = levels(6, 10.0, 1.0, pageOrigin);
            assertEquals(BookCoverage.FULL, BookCoverage.of(pageOrigin, PriceType.INSTABUY, sixAsks));
            assertEquals(BookCoverage.FULL, BookCoverage.of(pageOrigin, PriceType.INSTASELL, List.of()));

            var sevenLevels = List.of(
                    BookFixtures.level(10.0, 10, 1, pageOrigin),
                    BookFixtures.level(16.0, 10, 1, pageOrigin),
                    BookFixtures.level(11.0, 10, 1, pageOrigin),
                    BookFixtures.level(12.0, 10, 1, pageOrigin),
                    BookFixtures.level(13.0, 10, 1, pageOrigin),
                    BookFixtures.level(14.0, 10, 1, pageOrigin),
                    BookFixtures.level(15.0, 10, 1, pageOrigin));
            assertEquals(new BookCoverage.Through(16.0),
                    BookCoverage.of(pageOrigin, PriceType.INSTABUY, sevenLevels));
            assertEquals(new BookCoverage.Through(10.0),
                    BookCoverage.of(pageOrigin, PriceType.INSTASELL, sevenLevels));
        }

        @Test
        @DisplayName("derives FULL below 30 API levels and Through worst reported price at 30 levels")
        void apiSnapshotDerivesFullOrThroughWorstPrice() {
            var apiOrigin = new BazaarDataOrigin.ApiSnapshot(1_000L);

            var twentyNine = levels(29, 100.0, 1.0, apiOrigin);
            assertEquals(BookCoverage.FULL, BookCoverage.of(apiOrigin, PriceType.INSTABUY, twentyNine));

            var thirty = levels(30, 100.0, 1.0, apiOrigin);
            assertEquals(new BookCoverage.Through(129.0),
                    BookCoverage.of(apiOrigin, PriceType.INSTABUY, thirty));
            assertEquals(new BookCoverage.Through(100.0),
                    BookCoverage.of(apiOrigin, PriceType.INSTASELL, thirty));
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Union algebra")
    class UnionAlgebra {
        @ParameterizedTest(name = "{0}")
        @MethodSource("unionCases")
        @DisplayName("forms a commutative closed join over prefix coverages")
        void unionFormsClosedJoinOverPrefixCoverages(UnionCase testCase) {
            assertEquals(testCase.expected(), testCase.left().union(testCase.type(), testCase.right()));
            assertEquals(testCase.expected(), testCase.right().union(testCase.type(), testCase.left()));
        }

        Stream<UnionCase> unionCases() {
            return Stream.of(
                    new UnionCase("None is left identity", PriceType.INSTABUY,
                            BookCoverage.NONE, new BookCoverage.Through(50.0), new BookCoverage.Through(50.0)),
                    new UnionCase("None is right identity", PriceType.INSTASELL,
                            new BookCoverage.AheadOf(50.0), BookCoverage.NONE, new BookCoverage.AheadOf(50.0)),
                    new UnionCase("Full absorbs left", PriceType.INSTABUY,
                            BookCoverage.FULL, new BookCoverage.Through(50.0), BookCoverage.FULL),
                    new UnionCase("Full absorbs right", PriceType.INSTASELL,
                            new BookCoverage.AheadOf(50.0), BookCoverage.FULL, BookCoverage.FULL),
                    new UnionCase("INSTABUY higher boundary dominates", PriceType.INSTABUY,
                            new BookCoverage.Through(100.0), new BookCoverage.AheadOf(120.0), new BookCoverage.AheadOf(120.0)),
                    new UnionCase("INSTABUY higher Through dominates AheadOf", PriceType.INSTABUY,
                            new BookCoverage.Through(120.0), new BookCoverage.AheadOf(100.0), new BookCoverage.Through(120.0)),
                    new UnionCase("INSTASELL lower boundary dominates", PriceType.INSTASELL,
                            new BookCoverage.Through(100.0), new BookCoverage.AheadOf(80.0), new BookCoverage.AheadOf(80.0)),
                    new UnionCase("INSTABUY Through union AheadOf at equal boundary returns Through", PriceType.INSTABUY,
                            new BookCoverage.AheadOf(100.0), new BookCoverage.Through(100.0), new BookCoverage.Through(100.0)),
                    new UnionCase("INSTASELL Through union AheadOf at equal boundary returns Through", PriceType.INSTASELL,
                            new BookCoverage.Through(100.0), new BookCoverage.AheadOf(100.0), new BookCoverage.Through(100.0)),
                    new UnionCase("Equal AheadOf returns AheadOf", PriceType.INSTABUY,
                            new BookCoverage.AheadOf(100.0), new BookCoverage.AheadOf(100.0), new BookCoverage.AheadOf(100.0))
            );
        }

        record UnionCase(String label, PriceType type, BookCoverage left, BookCoverage right, BookCoverage expected) {
            @Override public String toString() { return label; }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static <O extends BazaarDataOrigin.Snapshot> List<PriceLevel<O>> levels(
            int count, double startPrice, double step, O origin
    ) {
        List<PriceLevel<O>> list = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            list.add(BookFixtures.level(startPrice + index * step, 100L, 1, origin));
        }
        return list;
    }
}
