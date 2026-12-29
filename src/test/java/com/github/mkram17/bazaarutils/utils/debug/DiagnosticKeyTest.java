package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.BazaarUtils;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("DiagnosticKey, DebugDumpTopic, & ErrorSource")
class DiagnosticKeyTest {
    @Nested
    @DisplayName("DiagnosticKey invariants and portability")
    class Portability {
        @Test
        @DisplayName("exposes canonical bundle key, qualified key formatting, and sameKeyAs")
        void exposesBundleAndQualifiedKeys() {
            assertEquals("bazaarutils:bundle", DiagnosticKey.BUNDLE.id().toString());
            assertEquals("bundle", DiagnosticKey.BUNDLE.fileStem());
            assertEquals("bundle", DiagnosticKey.BUNDLE.throttleKey());

            DebugDumpTopic screenOrders = DebugDumpTopic.of("screen/orders", "Screen: Orders", false);
            DiagnosticKey.Of<DiagnosticKey.Role.Dump> qualified = screenOrders.qualified("scr-42");
            assertEquals("bazaarutils:screen/orders", qualified.id().toString());
            assertEquals(List.of("scr-42"), qualified.qualifiers());
            assertEquals("screen-orders-scr-42", qualified.fileStem());
            assertEquals("screen/orders:scr-42", qualified.throttleKey());

            ErrorSource profileSave = ErrorSource.of("storage/profile/save");
            DiagnosticKey.Of<DiagnosticKey.Role.Error> chained = profileSave.with("orders").qualified("Apple");
            DiagnosticKey.Of<DiagnosticKey.Role.Error> multi = profileSave.with("orders", "Apple");
            assertEquals(multi, chained);
            assertTrue(multi.sameKeyAs(chained));
            assertEquals(List.of("orders", "Apple"), chained.qualifiers());
            assertEquals("storage-profile-save-orders-apple", chained.fileStem());
            assertEquals("storage/profile/save:orders:Apple", chained.throttleKey());

            DiagnosticKey.Qualified<?, ?> qualifiedBase = assertInstanceOf(DiagnosticKey.Qualified.class, chained);
            assertSame(profileSave, qualifiedBase.base());

            ErrorSource storageSave = ErrorSource.of("storage/data/save");
            DiagnosticKey.Of<DiagnosticKey.Role.Error> pathKey = storageSave.with(Path.of("sub/orders.json"));
            assertEquals("storage/data/save:sub/orders.json", pathKey.throttleKey());
            assertEquals("storage-data-save-sub-orders.json", pathKey.fileStem());

            assertTrue(screenOrders.sameKeyAs(DiagnosticKey.dump("screen/orders")));
            assertFalse(screenOrders.sameKeyAs(DiagnosticKey.dump("screen/orders").qualified("scr-1")));
        }

        @Test
        @DisplayName("allows single-segment Simple keys while requiring <group>/<leaf> on topics and error sources")
        void enforcesPathDepthRules() {
            DiagnosticKey.Of<DiagnosticKey.Role.Persisted> simple = DiagnosticKey.persisted("custom-stem");
            assertEquals("bazaarutils:custom-stem", simple.id().toString());
            assertEquals("custom-stem", simple.fileStem());

            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.of("general", "General"));
            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.id("single"));
            assertThrows(IllegalArgumentException.class, () -> ErrorSource.of("save"));
            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.of("system//general", "General"));
            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.of("/system/general", "General"));
            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.of("system/general/", "General"));
            assertThrows(IllegalArgumentException.class, () -> DiagnosticKey.dump(""));
            assertThrows(IllegalArgumentException.class, () -> DiagnosticKey.dump("a//b"));
            assertThrows(IllegalArgumentException.class, () -> DebugDumpTopic.of("system/general", "   "));
        }

        @ParameterizedTest(name = "sanitizeSegment({0}) -> {1}")
        @CsvSource(delimiter = '|', nullValues = {"<null>"}, value = {
                "<null>         | dump",
                "'   '          | dump",
                "'---'          | dump",
                "'!!!'          | dump",
                "'My File!@#'   | my-file",
                "'--ABC_1.2--'  | abc_1.2"
        })
        void sanitizesSegments(String raw, String expected) {
            assertEquals(expected, DiagnosticKey.sanitizeSegment(raw, "dump"));
        }

        @Test
        @DisplayName("guards Windows reserved filenames via Minecraft FileUtil.isPathPartPortable")
        void guardsReservedOsFilenames() {
            DiagnosticKey reserved = DiagnosticKey.dump(
                    Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "con"));
            assertEquals("con_", reserved.fileStem());
        }
    }

    @Nested
    @DisplayName("DebugDumpTopic metadata and group prefixes")
    class Topics {
        @Test
        @DisplayName("exposes key, leaf, titles, command path, and ancestor group prefixes")
        void exposesTopicMetadataAndPrefixes() {
            DebugDumpTopic general = DebugDumpTopic.of("system/general", "General");
            assertEquals("system/general", general.key());
            assertEquals("general", general.leaf());
            assertEquals("Bazaar Utils - General", general.documentTitle());
            assertEquals("/bu debug bazaarutils:system/general", general.commandPath());
            assertTrue(general.isBundled());
            assertEquals(List.of(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "system")),
                    general.groupPrefixes());

            DebugDumpTopic nested = DebugDumpTopic.of(
                    Identifier.fromNamespaceAndPath("addon", "market/orders/depth"),
                    "Depth",
                    false
            );
            assertEquals("market/orders/depth", nested.key());
            assertEquals("depth", nested.leaf());
            assertEquals("addon:market/orders/depth", nested.throttleKey());
            assertEquals("addon-market-orders-depth", nested.fileStem());
            assertEquals("/bu debug addon:market/orders/depth", nested.commandPath());
            assertFalse(nested.isBundled());
            assertEquals(List.of(
                            Identifier.fromNamespaceAndPath("addon", "market"),
                            Identifier.fromNamespaceAndPath("addon", "market/orders")),
                    nested.groupPrefixes());
        }
    }

    @Nested
    @DisplayName("ErrorSource default topics and Scope")
    class ErrorSources {
        @Test
        @DisplayName("preserves ordered unique default topic IDs across of, ofIds, and Scope")
        void preservesDefaultTopicsAndBuildsScopedErrors() {
            DebugDumpTopic history = DebugDumpTopic.of("screen/history", "Screen: History");
            DebugDumpTopic tax = DebugDumpTopic.of("data/tax", "Tax");
            DebugDumpTopic resolution = DebugDumpTopic.of("orders/resolution", "Resolution");
            DebugDumpTopic requests = DebugDumpTopic.of("orders/requests", "Requests");

            ErrorSource fromTopics = ErrorSource.of("data/orders/slot_collision", resolution, requests, resolution);
            ErrorSource fromIds = ErrorSource.ofIds("data/orders/slot_collision", resolution.id(), requests.id());
            assertEquals(fromTopics, fromIds);
            assertEquals(Set.of(resolution.id(), requests.id()), fromTopics.defaultTopics());
            assertEquals(List.of(resolution.id(), requests.id()), List.copyOf(fromTopics.defaultTopics()));

            ErrorSource.Scope scope = ErrorSource.scopeIds("parsers/instant_sell", history.id());
            ErrorSource miss = scope.of("miss");
            assertEquals("parsers/instant_sell/miss", miss.id().getPath());
            assertEquals(List.of(history.id()), List.copyOf(miss.defaultTopics()));

            ErrorSource withTax = scope.of("tax", tax);
            assertEquals("parsers/instant_sell/tax", withTax.id().getPath());
            assertEquals(List.of(history.id(), tax.id()), List.copyOf(withTax.defaultTopics()));

            ErrorSource withTaxId = scope.ofIds("tax", tax.id());
            assertEquals(withTax, withTaxId);

            assertThrows(IllegalArgumentException.class, () -> ErrorSource.scope(""));
            assertThrows(IllegalArgumentException.class, () -> ErrorSource.scope("bad//prefix"));
            assertThrows(IllegalArgumentException.class, () -> ErrorSource.scope("bad/").of("leaf"));
            assertThrows(IllegalArgumentException.class, () -> ErrorSource.scopeIds(
                    "valid/prefix", Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, "single")));
        }
    }
}
