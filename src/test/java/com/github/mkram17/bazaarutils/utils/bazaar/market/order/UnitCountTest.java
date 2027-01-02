package com.github.mkram17.bazaarutils.utils.bazaar.market.order;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.NumberScale;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("UnitCount")
class UnitCountTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Factories and invariants")
    class FactoriesAndInvariants {
        @Test
        @DisplayName("constructs ZERO singleton, exact counts, and collapses equal bounds to exact")
        void constructsZeroExactAndCollapsesEqualBounds() {
            UnitCount zero = UnitCount.exact(0);
            assertSame(UnitCount.ZERO, zero);
            assertTrue(zero.isZero());
            assertTrue(zero.isExact());
            assertFalse(zero.isTruncated());
            assertEquals("0", zero.describe());

            UnitCount collapsed = UnitCount.of(50, 50, 50);
            assertEquals(UnitCount.exact(50), collapsed);
            assertTrue(collapsed.isExact());
            assertEquals(50, collapsed.min());
            assertEquals(50, collapsed.max());
            assertEquals("50", collapsed.describe());
        }

        @Test
        @DisplayName("rejects negative and out-of-bounds unit counts")
        void rejectsNegativeAndOutOfBoundsCounts() {
            assertThrows(IllegalArgumentException.class, () -> UnitCount.exact(-1));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.of(-1, -1, 5));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.of(5, 10, 20));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.of(25, 10, 20));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.fromItemWire(-1, "1.4k"));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.fromCoinWire(-1, 10.0, NumberScale.THOUSAND));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.fromCoinWire(10, 0.0, NumberScale.THOUSAND));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.fromCoinWire(10, Double.NaN, null));
            assertThrows(IllegalArgumentException.class, () -> UnitCount.exact(10).clampMax(-1));
        }
    }

    @Nested
    @DisplayName("Closed interval algebra")
    class IntervalAlgebra {
        @Test
        @DisplayName("computes slack, containment, overlap, and describe")
        void computesSlackContainmentOverlapAndDescribe() {
            UnitCount bounded = UnitCount.of(100, 90, 130);
            assertEquals(90, bounded.min());
            assertEquals(130, bounded.max());
            assertEquals(10, bounded.lowerSlack());
            assertEquals(30, bounded.upperSlack());
            assertEquals(30, bounded.maxSlack());
            assertFalse(bounded.isExact());
            assertTrue(bounded.isTruncated());
            assertFalse(bounded.isZero());
            assertEquals("100~", bounded.describe());

            assertTrue(bounded.contains(90));
            assertTrue(bounded.contains(130));
            assertFalse(bounded.contains(89));
            assertFalse(bounded.contains(131));
            assertTrue(bounded.contains(85, 5));
            assertTrue(bounded.contains(135, 5));
            assertFalse(bounded.contains(136, 5));

            assertTrue(UnitCount.of(15, 10, 20).overlaps(UnitCount.of(25, 20, 30)));
            assertFalse(UnitCount.of(15, 10, 19).overlaps(UnitCount.of(25, 20, 30)));
        }

        @Test
        @DisplayName("intersects, advances monotonically, and spans intervals")
        void intersectsAdvancesAndSpansIntervals() {
            UnitCount a = UnitCount.of(100, 80, 120);
            UnitCount b = UnitCount.of(110, 100, 140);

            UnitCount met = a.intersect(b);
            assertNotNull(met);
            assertEquals(UnitCount.of(110, 100, 120), met);

            // Exact nominal wins when intersecting with a bounded interval
            assertEquals(UnitCount.exact(105), a.intersect(UnitCount.exact(105)));
            assertEquals(UnitCount.exact(105), UnitCount.exact(105).intersect(a));

            // Disjoint returns null
            assertNull(UnitCount.of(10, 0, 20).intersect(UnitCount.of(30, 25, 40)));

            // Monotonic advanceWith: narrows overlap, advances strictly higher, ignores strictly lower
            assertEquals(UnitCount.of(110, 100, 120), a.advanceWith(b));
            UnitCount higher = UnitCount.of(200, 150, 250);
            assertEquals(higher, a.advanceWith(higher));
            UnitCount lower = UnitCount.of(20, 10, 50);
            assertSame(a, a.advanceWith(lower));

            // Convex hull spanWith
            assertEquals(UnitCount.of(110, 80, 140), a.spanWith(b));
        }

        @Test
        @DisplayName("adds exact deltas, subtracts closed intervals, and clamps maxima")
        void addsSubtractsAndClamps() {
            UnitCount base = UnitCount.of(100, 80, 130);

            assertSame(base, base.plus(0, 200));
            assertEquals(UnitCount.of(120, 100, 150), base.plus(20, 200));
            assertEquals(UnitCount.of(120, 100, 140), base.plus(20, 140));
            assertEquals(UnitCount.exact(120), base.plus(50, 120));

            UnitCount subtrahend = UnitCount.of(30, 20, 40);
            assertSame(base, base.minus(UnitCount.ZERO));
            assertEquals(UnitCount.of(70, 40, 110), base.minus(subtrahend));

            UnitCount floored = UnitCount.of(10, 5, 15).minus(UnitCount.of(20, 18, 25));
            assertEquals(UnitCount.ZERO, floored);

            assertSame(base, base.clampMax(150));
            assertEquals(UnitCount.of(90, 80, 90), base.clampMax(90));
            assertEquals(UnitCount.exact(50), base.clampMax(50));
        }
    }

    @Nested
    @DisplayName("Wire preimage parsing")
    class WirePreimageParsing {
        @Test
        @DisplayName("parses item wire bounds with token and fallback magnitude scale")
        void parsesItemWireBounds() {
            UnitCount truncated = UnitCount.fromItemWire(1_400, "1.4k");
            assertEquals(1_400, truncated.amount());
            assertEquals(1_350, truncated.min());
            assertEquals(1_499, truncated.max());
            assertEquals(50, truncated.lowerSlack());
            assertEquals(99, truncated.upperSlack());

            UnitCount withoutToken = UnitCount.fromItemWire(1_400, null);
            assertEquals(truncated, withoutToken);

            UnitCount items = UnitCount.fromItemWire(12_300, "12.3k");
            assertEquals(12_250, items.min());
            assertEquals(12_399, items.max());
            assertTrue(items.contains(12_349));
            assertFalse(items.contains(9_999));

            // Amount below nominal - halfStep clamps min down to amount
            UnitCount clamped = UnitCount.fromItemWire(12_200, "12.3k");
            assertEquals(12_200, clamped.min());
            assertEquals(12_399, clamped.max());
        }

        @ParameterizedTest(name = "1.4k contains({0}, slack={1}) -> {2}")
        @CsvSource(delimiter = '|', value = {
                "1449 | 0  | true",
                "1499 | 0  | true",
                "1349 | 0  | false",
                "1349 | 10 | true"
        })
        @DisplayName("evaluates quantized wire containment across tolerance window")
        void evaluatesQuantizedContainment(int observed, int slack, boolean expected) {
            UnitCount reading = UnitCount.fromItemWire(1_400, "1.4k");
            boolean actual = slack == 0 ? reading.contains(observed) : reading.contains(observed, slack);
            assertEquals(expected, actual);
        }

        @Test
        @DisplayName("parses coin wire bounds for abbreviated and unabbreviated bands")
        void parsesCoinWireBounds() {
            UnitCount scaledCoins = UnitCount.fromCoinWire(200, 10.0, NumberScale.THOUSAND);
            assertEquals(195, scaledCoins.min());
            assertEquals(209, scaledCoins.max());
            assertTrue(scaledCoins.contains(204));
            assertFalse(scaledCoins.contains(150));

            UnitCount unabbreviated = UnitCount.fromCoinWire(100, 0.05, null);
            assertEquals(99, unabbreviated.min());
            assertEquals(101, unabbreviated.max());
        }
    }

    @Nested
    @DisplayName("Codec serialization")
    class CodecSerialization {
        @Test
        @DisplayName("encodes exact counts as JSON ints and bounded counts as objects and round-trips both")
        void roundTripsExactAndBoundedCodecs() {
            UnitCount exact = UnitCount.exact(42);
            JsonElement exactJson = UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, exact).getOrThrow();
            assertTrue(exactJson.isJsonPrimitive());
            assertTrue(exactJson.getAsJsonPrimitive().isNumber());
            assertEquals(42, exactJson.getAsInt());
            assertEquals(exact, UnitCount.CODEC.parse(JsonOps.INSTANCE, exactJson).getOrThrow());

            UnitCount bounded = UnitCount.fromItemWire(1_400, "1.4k");
            JsonElement boundedJson = UnitCount.CODEC.encodeStart(JsonOps.INSTANCE, bounded).getOrThrow();
            assertTrue(boundedJson.isJsonObject());
            assertTrue(boundedJson.getAsJsonObject().has("amount"));
            assertTrue(boundedJson.getAsJsonObject().has("bounds"));
            assertEquals(bounded, UnitCount.CODEC.parse(JsonOps.INSTANCE, boundedJson).getOrThrow());
        }

        @Test
        @DisplayName("returns DataResult.error instead of throwing for negative shorthand or invalid bounds")
        void rejectsInvalidInputsAsDataResultError() {
            assertTrue(UnitCount.CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive(-1)).isError());

            JsonObject outOfBounds = new JsonObject();
            outOfBounds.addProperty("amount", 5);
            JsonObject highBounds = new JsonObject();
            highBounds.addProperty("min_inclusive", 10);
            highBounds.addProperty("max_inclusive", 20);
            outOfBounds.add("bounds", highBounds);
            assertTrue(UnitCount.CODEC.parse(JsonOps.INSTANCE, outOfBounds).isError());

            JsonObject negativeMin = new JsonObject();
            negativeMin.addProperty("amount", 5);
            JsonObject negBounds = new JsonObject();
            negBounds.addProperty("min_inclusive", -1);
            negBounds.addProperty("max_inclusive", 10);
            negativeMin.add("bounds", negBounds);
            assertTrue(UnitCount.CODEC.parse(JsonOps.INSTANCE, negativeMin).isError());
        }
    }
}
