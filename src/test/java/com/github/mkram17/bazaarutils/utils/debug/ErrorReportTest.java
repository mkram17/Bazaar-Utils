package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.FabricEnvironment;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemLore;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("unit")
@DisplayName("ErrorReport")
class ErrorReportTest {
    private static final ErrorReport.TopicResolver EMPTY_RESOLVER = topicId -> Optional.empty();
    private static final ErrorSource TICK_ERROR = ErrorSource.of("runtime/tick_scheduler");
    private static final ErrorSource LOAD_ERROR = ErrorSource.of("storage/data/load");
    private static final ErrorSource PAGE_ORDER_ERROR = ErrorSource.of("parsers/page_order/miss");
    private static final DebugDumpTopic GENERAL_TOPIC = DebugDumpTopic.of("system/general", "General");
    private static final DebugDumpTopic API_TOPIC = DebugDumpTopic.of("data/api", "API");
    private static final DebugDumpTopic TAX_TOPIC = DebugDumpTopic.of("data/tax", "Tax");
    private static final DebugDumpTopic REQUESTS_TOPIC = DebugDumpTopic.of("orders/requests", "Requests");
    private static final DebugDumpTopic RESOLUTION_TOPIC = DebugDumpTopic.of("orders/resolution", "Resolution");
    private static final ErrorSource SLOT_COLLISION_ERROR =
            ErrorSource.of("data/orders/rendered/slot_collision", RESOLUTION_TOPIC, REQUESTS_TOPIC);

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    @Nested
    @DisplayName("Path sanitization")
    class PathSanitization {
        @Test
        @DisplayName("sanitizes null, gameDir, user.home, and external fallback paths via FabricEnvironment and Describable.path")
        void sanitizesNullGameDirUserHomeAndFallback(@TempDir Path tempDir) {
            assertEquals("<null>", FabricEnvironment.sanitizePath(null));

            Path gameDir = tempDir.resolve("mc-game");
            Path insideGameDir = gameDir.resolve("config/bazaarutils/orders.json");
            Path insideUserHome = Path.of(System.getProperty("user.home"), "bazaarutils-test", "data.json");
            Path outsideBoth = Path.of("/var/tmp/bazaarutils-outside/report.md");

            try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
                env.when(FabricEnvironment::getGameDir).thenReturn(Optional.of(gameDir));

                assertEquals("<gameDir>/config/bazaarutils/orders.json", FabricEnvironment.sanitizePath(insideGameDir));
                assertEquals("<gameDir>/config/bazaarutils/orders.json", Describable.path(insideGameDir).describe());
                assertEquals("~/bazaarutils-test/data.json", FabricEnvironment.sanitizePath(insideUserHome));
                assertEquals("report.md", FabricEnvironment.sanitizePath(outsideBoth));
            }

            try (MockedStatic<FabricEnvironment> env = mockStatic(FabricEnvironment.class, CALLS_REAL_METHODS)) {
                env.when(FabricEnvironment::getGameDir).thenReturn(Optional.empty());
                assertEquals("orders.json", FabricEnvironment.sanitizePath(insideGameDir));
            }
        }
    }

    @Nested
    @DisplayName("Cause unwrapping and cycle guard")
    class CauseUnwrappingAndCycleGuard {
        @Test
        @DisplayName("unwraps CompletionException and ExecutionException wrappers")
        void unwrapsAsyncWrappers() {
            var root = new IllegalStateException("root cause");
            var wrapped = new CompletionException(new ExecutionException(root));

            String unwrappedReport = ErrorReport.create().render(TICK_ERROR, "Async failed", wrapped, EMPTY_RESOLVER);

            assertTrue(unwrappedReport.contains("Exception: IllegalStateException: root cause"));
            assertFalse(unwrappedReport.contains("Root Cause:"));
        }

        @Test
        @DisplayName("renders root cause for chained exceptions and terminates cleanly on arbitrary cause cycles")
        void rendersRootCauseAndGuardsCyclicCauses() {
            var outer = new RuntimeException("outer", new IllegalArgumentException("inner"));
            String chainedReport = ErrorReport.create().render(LOAD_ERROR, "Chained", outer, EMPTY_RESOLVER);
            assertTrue(chainedReport.contains("Exception: RuntimeException: outer"));
            assertTrue(chainedReport.contains("Root Cause: IllegalArgumentException: inner"));

            // Even cycle terminates at the last unique node.
            var cycleA = new RuntimeException("cycle-a");
            var cycleB = new RuntimeException("cycle-b", cycleA);
            cycleA.initCause(cycleB);
            String cyclicReport = ErrorReport.create().render(LOAD_ERROR, "Cyclic", cycleA, EMPTY_RESOLVER);
            assertTrue(cyclicReport.contains("Exception: RuntimeException: cycle-a"));
            assertTrue(cyclicReport.contains("Root Cause: RuntimeException: cycle-b"));

            // Odd-length cycle oddA -> oddC -> oddB -> oddA terminates at the last unique node (odd-b).
            var oddA = new RuntimeException("odd-a");
            var oddB = new RuntimeException("odd-b", oddA);
            var oddC = new RuntimeException("odd-c", oddB);
            oddA.initCause(oddC);
            String oddCyclicReport = ErrorReport.create().render(LOAD_ERROR, "Odd cyclic", oddA, EMPTY_RESOLVER);
            assertTrue(oddCyclicReport.contains("Exception: RuntimeException: odd-a"));
            assertTrue(oddCyclicReport.contains("Root Cause: RuntimeException: odd-b"));
        }
    }

    @Nested
    @DisplayName("Diagnostic frames and item snapshots")
    class DiagnosticFramesAndItems {
        @Test
        @DisplayName("selects top two frames and up to four deduplicated mod frames")
        void selectsTopTwoAndDeduplicatedModFrames() {
            var exception = new RuntimeException("boom");
            StackTraceElement modA = new StackTraceElement("com.github.mkram17.bazaarutils.data.A", "mA", "A.java", 10);
            StackTraceElement modB = new StackTraceElement("com.github.mkram17.bazaarutils.data.B", "mB", "B.java", 20);
            StackTraceElement modC = new StackTraceElement("com.github.mkram17.bazaarutils.data.C", "mC", "C.java", 30);
            StackTraceElement modD = new StackTraceElement("com.github.mkram17.bazaarutils.data.D", "mD", "D.java", 40);
            StackTraceElement modE = new StackTraceElement("com.github.mkram17.bazaarutils.data.E", "mE", "E.java", 50);

            exception.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("java.lang.Thread", "run", "Thread.java", 1),
                    new StackTraceElement("net.minecraft.Client", "tick", "Client.java", 2),
                    new StackTraceElement("net.minecraft.Other", "ignored", "Other.java", 3),
                    modA,
                    modA,
                    modB,
                    modC,
                    modD,
                    modE
            });

            String rendered = ErrorReport.create().render(TICK_ERROR, "Frame check", exception, EMPTY_RESOLVER);

            assertTrue(rendered.contains("- java.lang.Thread.run(Thread.java:1)"));
            assertTrue(rendered.contains("- net.minecraft.Client.tick(Client.java:2)"));
            assertFalse(rendered.contains("net.minecraft.Other.ignored"));
            assertTrue(rendered.contains("data.A.mA"));
            assertTrue(rendered.contains("data.D.mD"));
            assertFalse(rendered.contains("data.E.mE"));
        }

        @Test
        @DisplayName("captures eager defensive item snapshot and renders empty slots")
        void capturesEagerItemSnapshotAndHandlesEmptyItems() {
            var nameRef = new AtomicReference<>("§6Enchanted Mithril");
            var loreRef = new AtomicReference<>(List.of("§7Unit price: §610 coins", "§eClick to claim!"));

            ItemStack stack = mock(ItemStack.class);
            when(stack.isEmpty()).thenReturn(false);
            when(stack.copy()).thenAnswer(invocation -> {
                String snapName = nameRef.get();
                List<String> snapLore = loreRef.get();
                ItemStack copy = mock(ItemStack.class);
                when(copy.getHoverName()).thenReturn(Component.literal(snapName));
                when(copy.getComponents()).thenReturn(componentsWithLore(snapLore));
                return copy;
            });

            ErrorReport report = ErrorReport.create()
                    .item("Hovered", 11, stack)
                    .item("EmptySlot", 12, null);

            nameRef.set("Mutated Name");
            loreRef.set(List.of("Mutated Lore"));

            String rendered = report.render(PAGE_ORDER_ERROR, "Bad slot", null, EMPTY_RESOLVER);

            assertTrue(rendered.contains("Hovered (slot#11):"));
            assertTrue(rendered.contains("Name: Enchanted Mithril"));
            assertTrue(rendered.contains("- Unit price: 10 coins"));
            assertTrue(rendered.contains("- Click to claim!"));
            assertFalse(rendered.contains("Mutated Name"));
            assertTrue(rendered.contains("EmptySlot: slot#12 <empty>"));
        }
    }

    @Nested
    @DisplayName("Topic resolution, default topics, and isolation")
    class TopicAttachmentAndIsolation {
        @Test
        @DisplayName("distinguishes pre-init null resolver from missing topic provider")
        void distinguishesPreInitNullResolverFromMissingTopicProvider() {
            String preInitReport = ErrorReport.withTopics(API_TOPIC)
                    .field("Phase", "early")
                    .render(TICK_ERROR, "Early failure", null, null);

            assertTrue(preInitReport.contains("Topic Unavailable (pre-init): data/api"));
            assertFalse(preInitReport.contains("system/general"));

            String missingProviderReport = ErrorReport.withTopics(API_TOPIC)
                    .render(TICK_ERROR, "Missing provider", null, EMPTY_RESOLVER);

            assertTrue(missingProviderReport.contains("Unknown Topic: data/api"));
            assertFalse(missingProviderReport.contains("system/general"));
        }

        @Test
        @DisplayName("automatically attaches ErrorSource default topics and deduplicates explicit topics")
        void attachesErrorSourceDefaultTopics() {
            List<Identifier> requested = new ArrayList<>();
            ErrorReport.TopicResolver resolver = new ErrorReport.TopicResolver() {
                @Override
                public Optional<DebugDocument> resolve(Identifier topicId) {
                    requested.add(topicId);
                    return Optional.of(DebugBuilder.build("Topic " + topicId.getPath(), dump -> dump.field("Key", topicId.getPath())));
                }

                @Override
                public List<Identifier> baselineTopics() {
                    return List.of(GENERAL_TOPIC.id());
                }
            };

            String rendered = ErrorReport.create()
                    .attach(RESOLUTION_TOPIC)
                    .render(SLOT_COLLISION_ERROR, "Collision", null, resolver);

            assertEquals(List.of(RESOLUTION_TOPIC.id(), REQUESTS_TOPIC.id(), GENERAL_TOPIC.id()), requested);
            assertTrue(rendered.contains("Topic orders/resolution:\n  Key: orders/resolution"));
            assertTrue(rendered.contains("Topic orders/requests:\n  Key: orders/requests"));
            assertTrue(rendered.contains("Topic system/general:\n  Key: system/general"));
        }

        @Test
        @DisplayName("deduplicates topics, appends GENERAL last, and isolates throwing providers")
        void deduplicatesTopicsAppendsGeneralLastAndIsolatesFailures() {
            List<Identifier> requestedTopics = new ArrayList<>();
            ErrorReport.TopicResolver resolver = new ErrorReport.TopicResolver() {
                @Override
                public Optional<DebugDocument> resolve(Identifier topicId) {
                    requestedTopics.add(topicId);
                    if (topicId.equals(API_TOPIC.id())) {
                        return Optional.of(DebugBuilder.build("API State", dump -> dump.field("ok", true)));
                    }
                    if (topicId.equals(GENERAL_TOPIC.id())) {
                        return Optional.of(DebugBuilder.build("General State", dump -> dump.field("version", "2.0")));
                    }
                    if (topicId.equals(TAX_TOPIC.id())) {
                        throw new IllegalStateException("tax broken");
                    }
                    return Optional.empty();
                }

                @Override
                public List<Identifier> baselineTopics() {
                    return List.of(GENERAL_TOPIC.id());
                }
            };

            String rendered = ErrorReport.withTopics(API_TOPIC, API_TOPIC, TAX_TOPIC)
                    .render(TICK_ERROR, "Topic test", null, resolver);

            assertEquals(
                    List.of(API_TOPIC.id(), TAX_TOPIC.id(), GENERAL_TOPIC.id()),
                    requestedTopics);

            int firstApi = rendered.indexOf("API State:");
            int lastApi = rendered.lastIndexOf("API State:");
            int taxFailure = rendered.indexOf("Attach Failed (data/tax): IllegalStateException: tax broken");
            int generalIdx = rendered.indexOf("General State:");

            assertTrue(firstApi > 0);
            assertEquals(firstApi, lastApi, "Duplicate topic must be attached only once");
            assertTrue(taxFailure > firstApi);
            assertTrue(generalIdx > taxFailure, "GENERAL topic must be appended at the end");
        }
    }

    private static DataComponentMap componentsWithLore(List<String> lines) {
        List<Component> components = lines.stream()
                .map(Component::literal)
                .map(Component.class::cast)
                .toList();
        return DataComponentMap.builder()
                .set(DataComponents.LORE, new ItemLore(components))
                .build();
    }
}
