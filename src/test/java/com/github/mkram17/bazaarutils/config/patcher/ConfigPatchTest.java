package com.github.mkram17.bazaarutils.config.patcher;

import com.github.mkram17.bazaarutils.config.patcher.ops.AddListPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.AddPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.CompoundPatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.MovePatch;
import com.github.mkram17.bazaarutils.config.patcher.ops.RemovePatch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Config patch operations")
class ConfigPatchTest {
    @Test
    void movingANestedSettingPreservesItsValueAndUnrelatedSettings() {
        var json = json("""
                {"old":{"rule":{"amount":100,"targets":["SELL_SACKS"]},"keep":42},"other":{"enabled":true}}
                """);
        var value = json.getAsJsonObject("old").get("rule").deepCopy();
        var unrelated = json.get("other").deepCopy();
        new MovePatch("old.rule", "inventory.restrictions.rule").patch(json);
        assertFalse(json.getAsJsonObject("old").has("rule"));
        assertEquals(42, json.getAsJsonObject("old").get("keep").getAsInt());
        assertEquals(unrelated, json.get("other"));
        assertEquals(value, json.getAsJsonObject("inventory").getAsJsonObject("restrictions").get("rule"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"old.missing", "missing.nested.rule", "other.enabled.rule"})
    void movingAMissingSettingDoesNotChangeTheConfig(String from) {
        var json = json("""
                {"old":{"keep":42},"other":{"enabled":true}}
                """);
        var before = json.deepCopy();
        assertDoesNotThrow(() -> new MovePatch(from, "inventory.rule").patch(json));
        assertEquals(before, json);
    }

    @Test
    void removingMissingFieldsIsSafeAndPreservesOtherSettings() {
        var json = json("""
                {"old":{"keep":42}}
                """);
        var before = json.deepCopy();
        new RemovePatch("old.missing").patch(json);
        new RemovePatch("missing.nested.rule").patch(json);
        assertEquals(before, json);
    }

    @Test
    void compoundPatchesRunInTheDeclaredOrder() {
        var json = json("""
                {"old":{"amount":123},"keep":true}
                """);
        var compound = new CompoundPatch(List.of(
                new MovePatch("old.amount", "intermediate.amount"),
                new MovePatch("intermediate.amount", "inventory.threshold"),
                new RemovePatch("intermediate")));
        assertSame(json, compound.apply(json));
        assertEquals(123, json.getAsJsonObject("inventory").get("threshold").getAsInt());
        assertFalse(json.getAsJsonObject("old").has("amount"));
        assertFalse(json.has("intermediate"));
        assertTrue(json.get("keep").getAsBoolean());
    }

    @Nested
    @DisplayName("AddPatch and AddListPatch")
    class AddAndAddListPatches {

        @Test
        @DisplayName("appends to nested arrays and top-level arrays without dots (regression guard)")
        void appendsToNestedAndTopLevelArrays() {
            var nested = json("""
                    {"section":{"items":["a"]},"keep":true}
                    """);
            new AddPatch("section.items", new JsonPrimitive("b")).patch(nested);
            new AddListPatch("section.items", List.of(new JsonPrimitive("c"), new JsonPrimitive("d"))).patch(nested);
            assertEquals(JsonParser.parseString("""
                    ["a","b","c","d"]
                    """), nested.getAsJsonObject("section").getAsJsonArray("items"));
            assertTrue(nested.get("keep").getAsBoolean());

            var topLevel = json("""
                    {"items":[1],"list":["first"]}
                    """);
            new AddPatch("list", new JsonPrimitive("second")).patch(topLevel);
            new AddListPatch("items", List.of(new JsonPrimitive(2), new JsonPrimitive(3))).patch(topLevel);

            assertEquals(JsonParser.parseString("""
                    ["first","second"]
                    """), topLevel.getAsJsonArray("list"));
            assertEquals(JsonParser.parseString("""
                    [1,2,3]
                    """), topLevel.getAsJsonArray("items"));
        }

        @ParameterizedTest(name = "target={0}")
        @ValueSource(strings = {"missing.items", "notObject.items", "section.missing", "section.notArray", "scalar"})
        @DisplayName("leaves config unchanged when parent is missing/non-object or target is missing/non-array")
        void leavesConfigUnchangedForInvalidTargets(String path) {
            var json = json("""
                    {"notObject":42,"scalar":"text","section":{"notArray":{"k":"v"}}}
                    """);
            var before = json.deepCopy();

            assertDoesNotThrow(() -> new AddPatch(path, new JsonPrimitive("x")).patch(json));
            assertDoesNotThrow(() -> new AddListPatch(path, List.of(new JsonPrimitive("x"))).patch(json));
            assertEquals(before, json);
        }

        @Test
        @DisplayName("empty inserts list is a no-op")
        void emptyInsertsIsNoOp() {
            var json = json("""
                    {"items":[1,2]}
                    """);
            JsonArray before = json.getAsJsonArray("items").deepCopy();

            new AddListPatch("items", List.of()).patch(json);
            assertEquals(before, json.getAsJsonArray("items"));
        }
    }

    @Nested
    @DisplayName("Patch codecs")
    class PatchCodecs {

        record PatchCase(String label, Patch patch, String expectedType) {
            @Override
            public String toString() {
                return label;
            }
        }

        static Stream<PatchCase> allPatchSubtypes() {
            return Stream.of(
                    new PatchCase("MovePatch", new MovePatch("a.b", "c.d"), "bazaarutils:move"),
                    new PatchCase("RemovePatch", new RemovePatch("old.key"), "bazaarutils:remove"),
                    new PatchCase("AddPatch", new AddPatch("list", new JsonPrimitive("item")), "bazaarutils:add"),
                    new PatchCase(
                            "AddListPatch",
                            new AddListPatch("items", List.of(new JsonPrimitive(1), new JsonPrimitive(2))),
                            "bazaarutils:add_list"
                    ),
                    new PatchCase(
                            "CompoundPatch",
                            new CompoundPatch(List.of(
                                    new MovePatch("a.b", "c.d"),
                                    new RemovePatch("old.key"),
                                    new AddPatch("list", new JsonPrimitive("item")),
                                    new AddListPatch("items", List.of(new JsonPrimitive(1), new JsonPrimitive(2)))
                            )),
                            "bazaarutils:compound"
                    )
            );
        }

        @ParameterizedTest(name = "{0}")
        @MethodSource("allPatchSubtypes")
        @DisplayName("round-trips every Patch subtype via both Patch.CODEC and ConfigPatches.CODEC")
        void roundTripsAllPatchSubtypes(PatchCase testCase) {
            JsonElement encodedByPatch = Patch.CODEC.encodeStart(JsonOps.INSTANCE, testCase.patch()).getOrThrow();
            assertEquals(testCase.expectedType(), encodedByPatch.getAsJsonObject().get("type").getAsString());
            assertEquals(testCase.patch(), Patch.CODEC.parse(JsonOps.INSTANCE, encodedByPatch).getOrThrow());

            JsonElement encodedByConfigPatches = ConfigPatches.CODEC.encodeStart(JsonOps.INSTANCE, testCase.patch()).getOrThrow();
            assertEquals(encodedByPatch, encodedByConfigPatches);
            assertEquals(testCase.patch(), ConfigPatches.CODEC.parse(JsonOps.INSTANCE, encodedByConfigPatches).getOrThrow());
        }

        @Test
        @DisplayName("rejects unknown patch type")
        void rejectsUnknownPatchType() {
            JsonObject unknown = new JsonObject();
            unknown.addProperty("type", "bazaarutils:unknown_patch");
            assertTrue(Patch.CODEC.parse(JsonOps.INSTANCE, unknown).isError());
            assertTrue(ConfigPatches.CODEC.parse(JsonOps.INSTANCE, unknown).isError());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }
}
