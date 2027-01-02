package com.github.mkram17.bazaarutils.utils.codecs;

import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.notifications.NotificationBatchBuffer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.resources.Identifier;
import net.minecraft.util.InclusiveRange;
import net.minecraft.util.StringRepresentable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("CodecUtils combinators")
class CodecUtilsTest {
    @Test
    void roundTripsBuiltInUuidIdentifierIntRangeAndZonedDateTimeCodecs() {
        UUID uuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174009");
        assertEquals(uuid, roundTrip(CodecUtils.UUID, uuid));

        Identifier id = Identifier.fromNamespaceAndPath("bazaarutils", "sample_entry");
        assertEquals(id, roundTrip(CodecUtils.IDENTIFIER, id));

        InclusiveRange<Integer> range = new InclusiveRange<>(2, 10);
        assertEquals(range, roundTrip(CodecUtils.INT_RANGE, range));

        ZonedDateTime timestamp = ZonedDateTime.of(2026, 6, 15, 12, 0, 30, 0, ZoneOffset.UTC);
        assertTrue(timestamp.isEqual(roundTrip(CodecUtils.ZONED_DATE_TIME, timestamp)));
    }

    @ParameterizedTest(name = "INT_KEY \"{0}\" -> valid={1}")
    @CsvSource(delimiter = '|', value = {
            "0                   | true",
            "-42                 | true",
            "abc                 | false",
            "9999999999999999999 | false"
    })
    void parsesAndRejectsIntMapKeys(String raw, boolean expectValid) {
        assertEquals(expectValid, CodecUtils.INT_KEY.parse(JsonOps.INSTANCE, new JsonPrimitive(raw)).isSuccess());
    }

    @ParameterizedTest(name = "LONG_KEY \"{0}\" -> valid={1}")
    @CsvSource(delimiter = '|', value = {
            "9223372036854775807 | true",
            "-1                  | true",
            "not-a-long          | false"
    })
    void parsesAndRejectsLongMapKeys(String raw, boolean expectValid) {
        assertEquals(expectValid, CodecUtils.LONG_KEY.parse(JsonOps.INSTANCE, new JsonPrimitive(raw)).isSuccess());
    }

    @Test
    void returnsDataResultErrorForMalformedZonedDateTimeAndUnknownEnum() {
        assertTrue(CodecUtils.ZONED_DATE_TIME.parse(JsonOps.INSTANCE, new JsonPrimitive("not-a-timestamp")).isError());

        Codec<TransactionType.Side> sideCodec = CodecUtils.enumCodec(TransactionType.Side.class);
        assertEquals(TransactionType.Side.BUY, sideCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("BUY")).getOrThrow());
        assertTrue(sideCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("UNKNOWN")).isError());

        var reasonCodec = CodecUtils.stringRepresentableCodec(NotificationBatchBuffer.FlushReason::values);
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_WAIT_ELAPSED,
                reasonCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("max_wait_elapsed")).getOrThrow());
        assertEquals(NotificationBatchBuffer.FlushReason.MAX_WAIT_ELAPSED,
                reasonCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("MAX_WAIT_ELAPSED")).getOrThrow());
        assertTrue(reasonCodec.parse(JsonOps.INSTANCE, new JsonPrimitive("nope")).isError());

        assertThrows(IllegalStateException.class,
                () -> CodecUtils.stringRepresentableCodec(CollidingEnum::values));

        Codec<String> nonBlank = CodecUtils.validated(Codec.STRING, value -> {
            if (value.isBlank()) {
                throw new IllegalArgumentException("must not be blank");
            }
        });
        assertEquals("ok", nonBlank.parse(JsonOps.INSTANCE, new JsonPrimitive("ok")).getOrThrow());
        assertTrue(nonBlank.parse(JsonOps.INSTANCE, new JsonPrimitive("   ")).isError());
    }

    @Test
    void mutableListReturnsMutableCopyAndImmutableSetDeduplicatesAndLocks() {
        Codec<List<String>> mutableListCodec = CodecUtils.mutableList(Codec.STRING);
        JsonElement listJson = mutableListCodec.encodeStart(JsonOps.INSTANCE, List.of("a", "b")).getOrThrow();
        List<String> decodedList = mutableListCodec.parse(JsonOps.INSTANCE, listJson).getOrThrow();
        decodedList.add("c");
        assertEquals(List.of("a", "b", "c"), decodedList);

        Codec<Set<String>> immutableSetCodec = CodecUtils.immutableSet(Codec.STRING);
        JsonElement dupJson = Codec.STRING.listOf().encodeStart(JsonOps.INSTANCE, List.of("x", "y", "x")).getOrThrow();
        Set<String> decodedSet = immutableSetCodec.parse(JsonOps.INSTANCE, dupJson).getOrThrow();
        assertEquals(Set.of("x", "y"), decodedSet);
        assertThrows(UnsupportedOperationException.class, () -> decodedSet.add("z"));
    }

    @Nested
    @DisplayName("withShorthand")
    class WithShorthand {
        private record Span(int value, int min, int max) {
            boolean isExact() {
                return value == min && value == max;
            }
        }

        private static final Codec<Span> FULL_CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("value").forGetter(Span::value),
                Codec.INT.fieldOf("min").forGetter(Span::min),
                Codec.INT.fieldOf("max").forGetter(Span::max)
        ).apply(instance, Span::new));

        private static final Codec<Span> SPAN_CODEC = CodecUtils.withShorthand(
                Codec.INT,
                FULL_CODEC,
                value -> new Span(value, value, value),
                Span::isExact,
                Span::value
        );

        @Test
        @DisplayName("encodes shorthand when predicate matches and full object otherwise")
        void encodesCompactOrFullRepresentation() {
            JsonElement compact = SPAN_CODEC.encodeStart(JsonOps.INSTANCE, new Span(42, 42, 42)).getOrThrow();
            assertTrue(compact.isJsonPrimitive());
            assertEquals(42, compact.getAsInt());

            JsonElement full = SPAN_CODEC.encodeStart(JsonOps.INSTANCE, new Span(10, 8, 12)).getOrThrow();
            assertTrue(full.isJsonObject());
            assertEquals(10, full.getAsJsonObject().get("value").getAsInt());
            assertEquals(8, full.getAsJsonObject().get("min").getAsInt());
            assertEquals(12, full.getAsJsonObject().get("max").getAsInt());
        }

        @Test
        @DisplayName("decodes both forms and returns error when neither codec matches")
        void decodesBothFormsAndRejectsInvalidInput() {
            assertEquals(new Span(7, 7, 7), SPAN_CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive(7)).getOrThrow());

            JsonObject obj = new JsonObject();
            obj.addProperty("value", 10);
            obj.addProperty("min", 8);
            obj.addProperty("max", 12);
            assertEquals(new Span(10, 8, 12), SPAN_CODEC.parse(JsonOps.INSTANCE, obj).getOrThrow());

            assertTrue(SPAN_CODEC.parse(JsonOps.INSTANCE, new JsonPrimitive("bad")).isError());
        }
    }

    @Nested
    @DisplayName("catching")
    class Catching {
        @Test
        @DisplayName("turns IllegalArgumentException during decode into DataResult.error")
        void catchesIllegalArgumentExceptionOnDecode() {
            Codec<Integer> positive = CodecUtils.catching(Codec.INT.xmap(
                    value -> {
                        if (value <= 0) {
                            throw new IllegalArgumentException("must be positive");
                        }

                        return value;
                    },
                    value -> value
            ));

            assertEquals(5, positive.parse(JsonOps.INSTANCE, new JsonPrimitive(5)).getOrThrow());
            var error = positive.parse(JsonOps.INSTANCE, new JsonPrimitive(-3));
            assertTrue(error.isError());
            assertTrue(error.error().orElseThrow().message().contains("must be positive"));
        }
    }

    private static <T> T roundTrip(Codec<T> codec, T value) {
        JsonElement encoded = codec.encodeStart(JsonOps.INSTANCE, value).getOrThrow();
        return codec.parse(JsonOps.INSTANCE, encoded).getOrThrow();
    }

    private enum CollidingEnum implements StringRepresentable {
        LOWER("same"),
        UPPER("SAME");

        private final String name;

        CollidingEnum(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }
    }
}
