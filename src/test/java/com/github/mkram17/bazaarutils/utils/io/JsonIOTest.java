package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.testsupport.utils.bazaar.market.OrderFixtures;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderProgress;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderSlotPosition;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.google.gson.JsonObject;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("JsonIO")
@ExtendWith(MockitoExtension.class)
class JsonIOTest {
    @Nested
    @DisplayName("Atomic writes")
    class AtomicWrites {
        @Test
        @DisplayName("writes UTF-8 payload, creates parent directories, and leaves no temp files")
        void writesUtf8AndCreatesParentDirectories(@TempDir Path dir) throws IOException {
            Path nested = dir.resolve("nested/sub/data.json");
            String payload = "{\"greeting\":\"héllo — Bazaar\"}";

            FileIO.writeStringAtomic(nested, payload);

            assertEquals(payload, Files.readString(nested, StandardCharsets.UTF_8));
            try (var siblings = Files.list(nested.getParent())) {
                assertEquals(List.of(nested), siblings.toList(), "No lingering .tmp files allowed");
            }
        }

        @Test
        @DisplayName("cleans up temp file when atomic move fails")
        void cleansUpTempFileOnMoveFailure(@TempDir Path dir) throws IOException {
            Path blockingDir = dir.resolve("blocked");
            Files.createDirectories(blockingDir.resolve("keep"));

            assertThrows(IOException.class, () -> FileIO.writeStringAtomic(blockingDir, "{\"ok\":true}"));

            try (var rootFiles = Files.list(dir)) {
                List<Path> temps = rootFiles
                        .filter(path -> path.getFileName().toString().endsWith(".tmp"))
                        .toList();
                assertTrue(temps.isEmpty(), "Temp file must be cleaned up on atomic write failure");
            }
        }
    }

    @Nested
    @DisplayName("Schema migration chain")
    class MigrationChain {
        @Spy
        private SchemaMigrationObserver observer = new SchemaMigrationObserver();

        @Test
        @DisplayName("runs sequential v0 -> v1 -> v2 codec migrations in order")
        void runsSequentialMigrationChainInOrder(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("migrated.json");
            JsonIO.writeAtomic(file, 0, TestSchemaFixture.codecFor(0), new MigratedModel("Mithril", 0));

            JsonIO.ReadResult<MigratedModel> migrated = JsonIO.readAndMigrate(
                    file,
                    2,
                    version -> TestSchemaFixture.observedCodecFor(version, observer));

            assertTrue(migrated.migrated());
            assertEquals(0, migrated.fileVersion());
            assertEquals(new MigratedModel("Mithril-v1", 2), migrated.value());

            InOrder inOrder = Mockito.inOrder(observer);
            inOrder.verify(observer).onDecode(0);
            inOrder.verify(observer).onEncode(1);
            inOrder.verify(observer).onDecode(1);
            inOrder.verify(observer).onEncode(2);
            inOrder.verify(observer).onDecode(2);
            inOrder.verifyNoMoreInteractions();
        }

        @Test
        @DisplayName("reports migrated=false when reading a file already at target version")
        void reportsNotMigratedAtCurrentVersion(@TempDir Path dir) throws IOException {
            Path upToDateFile = dir.resolve("current.json");
            JsonIO.writeAtomic(
                    upToDateFile,
                    2,
                    TestSchemaFixture.codecFor(2),
                    new MigratedModel("Gold", 2));

            JsonIO.ReadResult<MigratedModel> current =
                    JsonIO.readAndMigrate(upToDateFile, 2, TestSchemaFixture::codecFor);

            assertFalse(current.migrated());
            assertEquals(2, current.fileVersion());
            assertEquals(new MigratedModel("Gold", 2), current.value());
        }
    }

    @Nested
    @DisplayName("Envelope validation")
    class EnvelopeValidation {
        @Test
        @DisplayName("refuses downgrade when file version exceeds target version")
        void refusesDowngradeFromFutureVersion(@TempDir Path dir) throws IOException {
            Path futureFile = dir.resolve("future.json");
            Files.writeString(futureFile, "{\"@bazaarutils:version\": 5, \"@bazaarutils:data\": {}}", StandardCharsets.UTF_8);

            assertThrows(IllegalStateException.class,
                    () -> JsonIO.readAndMigrate(futureFile, 2, TestSchemaFixture::codecFor));
        }

        @Test
        @DisplayName("rejects non-object JSON root")
        void rejectsNonObjectRoot(@TempDir Path dir) throws IOException {
            Path arrayFile = dir.resolve("array.json");
            Files.writeString(arrayFile, "[1, 2, 3]", StandardCharsets.UTF_8);

            assertThrows(IllegalStateException.class,
                    () -> JsonIO.readAndMigrate(arrayFile, 2, TestSchemaFixture::codecFor));
        }

        @Test
        @DisplayName("rejects envelope missing data field")
        void rejectsMissingDataField(@TempDir Path dir) throws IOException {
            Path missingData = dir.resolve("missing-data.json");
            Files.writeString(missingData, "{\"@bazaarutils:version\": 1}", StandardCharsets.UTF_8);

            assertThrows(IllegalStateException.class,
                    () -> JsonIO.readAndMigrate(missingData, 2, TestSchemaFixture::codecFor));
        }

        @Test
        @DisplayName("rejects envelope missing version field")
        void rejectsMissingVersionField(@TempDir Path dir) throws IOException {
            Path missingVersion = dir.resolve("missing-version.json");
            Files.writeString(missingVersion, "{\"@bazaarutils:data\": {}}", StandardCharsets.UTF_8);

            assertThrows(IllegalStateException.class,
                    () -> JsonIO.readAndMigrate(missingVersion, 2, TestSchemaFixture::codecFor));
        }
    }

    @Nested
    @DisplayName("Corruption quarantine")
    class Quarantine {
        @Test
        @DisplayName("moves corrupt file preserving raw bytes and no-ops when absent")
        void movesCorruptFileAndNoOpsWhenAbsent(@TempDir Path dir) throws IOException {
            Path corrupt = dir.resolve("orders.json");
            byte[] rawBytes = "not valid json\u0000raw".getBytes(StandardCharsets.UTF_8);
            Files.write(corrupt, rawBytes);

            JsonIO.INSTANCE.quarantine(corrupt);

            assertFalse(Files.exists(corrupt));
            List<Path> backups;
            try (var files = Files.list(dir)) {
                backups = files
                        .filter(path -> path.getFileName().toString().startsWith("orders.json.corrupt-"))
                        .toList();
            }
            assertEquals(1, backups.size());
            assertArrayEquals(rawBytes, Files.readAllBytes(backups.getFirst()));

            JsonIO.INSTANCE.quarantine(dir.resolve("absent.json"));
            try (var files = Files.list(dir)) {
                assertEquals(1, files.count());
            }
        }
    }

    @Nested
    @DisplayName("Order codec round-trip")
    class OrderCodecRoundTrip {
        @Test
        @DisplayName("persists and reloads orders covering all sealed codec variants")
        void persistsAndReloadsSealedOrderVariants(@TempDir Path dir) throws IOException {
            List<Order> orders = List.of(
                    OrderFixtures.buy("ENCHANTED_MITHRIL")
                            .price(125.5)
                            .amount(64)
                            .fill(32)
                            .claimed(16)
                            .slot(11)
                            .status(new OrderStatus.Partial(1_000L, 2_000L))
                            .placedAt(500L)
                            .lastUpdatedAt(2_000L)
                            .attribution(OrderAttribution.Self.INSTANCE)
                            .expiresAt(99_000L)
                            .build(),
                    OrderFixtures.sell("BOOSTER_COOKIE")
                            .price(new PriceInfo.Implied(12_500.0, 200, 12_499.5, 12_500.5))
                            .amount(2_000)
                            .progress(new OrderProgress(UnitCount.fromItemWire(1_400, "1.4k"), UnitCount.of(500, 450, 550), 1_500))
                            .slot(new OrderSlotPosition.OffScreen(3))
                            .status(new OrderStatus.Expired(5_000L, new OrderStatus.Filled(4_000L)))
                            .placedAt(1_000L)
                            .lastUpdatedAt(5_000L)
                            .attribution(OrderAttribution.SelfInCoop.INSTANCE)
                            .build(),
                    OrderFixtures.buy("RECOMBOBULATOR_3000")
                            .unknownPrice()
                            .amount(64)
                            .fill(64)
                            .claimed(64)
                            .slot(OrderSlotPosition.Terminal.INSTANCE)
                            .status(new OrderStatus.Claimed(6_000L))
                            .placedAt(2_000L)
                            .lastUpdatedAt(6_000L)
                            .attribution(OrderAttribution.CoopPeer.UNKNOWN)
                            .build(),
                    OrderFixtures.sell("STOCK_OF_STONKS")
                            .price(50.0)
                            .amount(16)
                            .progress(OrderProgress.EMPTY)
                            .slot(OrderSlotPosition.Terminal.INSTANCE)
                            .status(new OrderStatus.Cancelled(7_000L))
                            .placedAt(3_000L)
                            .lastUpdatedAt(7_000L)
                            .attribution(OrderAttribution.CoopPeer.of("Teammate"))
                            .build(),
                    OrderFixtures.buy("HYPER_CATALYST")
                            .price(10.0)
                            .amount(10)
                            .progress(OrderProgress.EMPTY)
                            .slot(OrderSlotPosition.Unknown.INSTANCE)
                            .status(OrderStatus.Set.INSTANCE)
                            .placedAt(4_000L)
                            .lastUpdatedAt(4_000L)
                            .attribution(OrderAttribution.Self.INSTANCE)
                            .build()
            );

            Path ordersFile = dir.resolve("user-orders.json");
            Codec<List<Order>> listCodec = Codec.list(Order.CODEC);

            JsonIO.writeAtomic(ordersFile, 1, listCodec, orders);
            JsonIO.ReadResult<List<Order>> loaded =
                    JsonIO.readAndMigrate(ordersFile, 1, version -> listCodec);

            assertFalse(loaded.migrated());
            assertEquals(1, loaded.fileVersion());
            assertEquals(orders, loaded.value());
        }
    }

    @Nested
    @DisplayName("JSON path navigation")
    class PathNavigation {
        @Test
        @DisplayName("navigates existing paths, returns null on missing/non-object, and creates intermediate objects")
        void navigatesAndCreatesNestedObjects() {
            JsonObject root = new JsonObject();
            assertSame(root, JsonIO.getPath(root, null));
            assertSame(root, JsonIO.getPath(root, ""));
            assertSame(root, JsonIO.getOrCreatePath(root, null));
            assertSame(root, JsonIO.getOrCreatePath(root, ""));

            JsonObject leaf = JsonIO.getOrCreatePath(root, "a.b.c");
            leaf.addProperty("value", 42);

            assertSame(leaf, JsonIO.getPath(root, "a.b.c"));
            assertEquals(42, JsonIO.getPath(root, "a.b.c.value").getAsInt());
            assertNull(JsonIO.getPath(root, "a.b.c.value.deeper"));
            assertNull(JsonIO.getPath(root, "a.missing.c"));

            JsonObject replaced = JsonIO.getOrCreatePath(root, "a.b.c.value.sub");
            assertNotNull(replaced);
            assertTrue(JsonIO.getPath(root, "a.b.c.value").isJsonObject());
        }
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    static class SchemaMigrationObserver {
        void onDecode(int version) {}

        void onEncode(int version) {}
    }

    private record MigratedModel(String name, int revision) {}

    private static final class TestSchemaFixture {
        private static final SchemaMigrationObserver NO_OP = new SchemaMigrationObserver();

        private TestSchemaFixture() {}

        static Codec<MigratedModel> codecFor(int version) {
            return observedCodecFor(version, NO_OP);
        }

        static Codec<MigratedModel> observedCodecFor(int version, SchemaMigrationObserver observer) {
            return switch (version) {
                case 0 -> RecordCodecBuilder.create(instance -> instance.group(
                        Codec.STRING.fieldOf("legacyName").forGetter(MigratedModel::name)
                ).apply(instance, name -> {
                    observer.onDecode(0);
                    return new MigratedModel(name, 0);
                }));
                case 1 -> RecordCodecBuilder.create(instance -> instance.group(
                        Codec.STRING.fieldOf("name").forGetter(MigratedModel::name),
                        Codec.INT.fieldOf("rev").forGetter(model -> {
                            observer.onEncode(1);
                            return Math.max(1, model.revision());
                        })
                ).apply(instance, (name, rev) -> {
                    observer.onDecode(1);
                    return new MigratedModel(name + "-v1", rev);
                }));
                case 2 -> RecordCodecBuilder.create(instance -> instance.group(
                        Codec.STRING.fieldOf("title").forGetter(model -> {
                            observer.onEncode(2);
                            return model.name();
                        }),
                        Codec.INT.fieldOf("rev").forGetter(model -> Math.max(2, model.revision()))
                ).apply(instance, (title, rev) -> {
                    observer.onDecode(2);
                    return new MigratedModel(title, rev);
                }));
                default -> throw new IllegalArgumentException("Unsupported version: " + version);
            };
        }
    }
}
