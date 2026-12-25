package com.github.mkram17.bazaarutils.utils.debug;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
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
    private static final ErrorReport.TopicResolver EMPTY_RESOLVER = topic -> Optional.empty();

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("Path sanitization")
    class PathSanitization {
        @Test
        @DisplayName("sanitizes null, gameDir, user.home, and external fallback paths")
        void sanitizesNullGameDirUserHomeAndFallback(@TempDir Path tempDir) {
            assertEquals("<null>", ErrorReport.sanitizePath(null));

            Path gameDir = tempDir.resolve("mc-game");
            Path insideGameDir = gameDir.resolve("config/bazaarutils/orders.json");
            Path insideUserHome = Path.of(System.getProperty("user.home"), "bazaarutils-test", "data.json");
            Path outsideBoth = Path.of("/var/tmp/bazaarutils-outside/report.md");

            try (MockedStatic<FabricLoader> fabric = mockStatic(FabricLoader.class)) {
                FabricLoader loader = mock(FabricLoader.class);
                when(loader.getGameDir()).thenReturn(gameDir);
                fabric.when(FabricLoader::getInstance).thenReturn(loader);

                assertEquals("<gameDir>/config/bazaarutils/orders.json", ErrorReport.sanitizePath(insideGameDir));
                assertEquals("~/bazaarutils-test/data.json", ErrorReport.sanitizePath(insideUserHome));
                assertEquals("report.md", ErrorReport.sanitizePath(outsideBoth));
            }

            try (MockedStatic<FabricLoader> fabric = mockStatic(FabricLoader.class)) {
                fabric.when(FabricLoader::getInstance).thenThrow(new IllegalStateException("uninitialized"));
                assertEquals("orders.json", ErrorReport.sanitizePath(insideGameDir));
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

            String unwrappedReport = ErrorReport.create().render("async", "Async failed", wrapped, EMPTY_RESOLVER);

            assertTrue(unwrappedReport.contains("Exception: IllegalStateException: root cause"));
            assertFalse(unwrappedReport.contains("Root Cause:"));
        }

        @Test
        @DisplayName("renders root cause for chained exceptions and terminates cleanly on cyclic causes")
        void rendersRootCauseAndGuardsCyclicCauses() {
            var outer = new RuntimeException("outer", new IllegalArgumentException("inner"));
            String chainedReport = ErrorReport.create().render("chain", "Chained", outer, EMPTY_RESOLVER);
            assertTrue(chainedReport.contains("Exception: RuntimeException: outer"));
            assertTrue(chainedReport.contains("Root Cause: IllegalArgumentException: inner"));

            // Circular cause chain terminates cleanly within depth-16 bound.
            var cycleA = new RuntimeException("cycle-a");
            var cycleB = new RuntimeException("cycle-b", cycleA);
            cycleA.initCause(cycleB);
            String cyclicReport = ErrorReport.create().render("cycle", "Cyclic", cycleA, EMPTY_RESOLVER);
            assertTrue(cyclicReport.contains("Exception: RuntimeException: cycle-a"));

            // Odd-length cycle lands on a distinct node at depth 16 and renders Root Cause.
            var oddA = new RuntimeException("odd-a");
            var oddB = new RuntimeException("odd-b", oddA);
            var oddC = new RuntimeException("odd-c", oddB);
            oddA.initCause(oddC);
            String oddCyclicReport = ErrorReport.create().render("odd-cycle", "Odd cyclic", oddA, EMPTY_RESOLVER);
            assertTrue(oddCyclicReport.contains("Exception: RuntimeException: odd-a"));
            assertTrue(oddCyclicReport.contains("Root Cause: RuntimeException:"));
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

            String rendered = ErrorReport.create().render("frames", "Frame check", exception, EMPTY_RESOLVER);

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

            // Mutate original stack after recording; report must retain the eager snapshot.
            nameRef.set("Mutated Name");
            loreRef.set(List.of("Mutated Lore"));

            String rendered = report.render("item", "Bad slot", null, EMPTY_RESOLVER);

            assertTrue(rendered.contains("Hovered (slot#11):"));
            assertTrue(rendered.contains("Name: Enchanted Mithril"));
            assertTrue(rendered.contains("- Unit price: 10 coins"));
            assertTrue(rendered.contains("- Click to claim!"));
            assertFalse(rendered.contains("Mutated Name"));
            assertTrue(rendered.contains("EmptySlot: slot#12 <empty>"));
        }
    }

    @Nested
    @DisplayName("Topic resolution, attachment, and isolation")
    class TopicAttachmentAndIsolation {
        @Test
        @DisplayName("distinguishes pre-init null resolver from missing topic provider")
        void distinguishesPreInitNullResolverFromMissingTopicProvider() {
            String preInitReport = ErrorReport.withTopics(DebugDumpTopic.API)
                    .field("Phase", "early")
                    .render("test.early", "Early failure", null, null);

            assertTrue(preInitReport.contains("Topic Unavailable (pre-init): api"));
            assertTrue(preInitReport.contains("Topic Unavailable (pre-init): general"));

            String missingProviderReport = ErrorReport.withTopics(DebugDumpTopic.API)
                    .render("test.missing", "Missing provider", null, EMPTY_RESOLVER);

            assertTrue(missingProviderReport.contains("Unknown Topic: api"));
            assertTrue(missingProviderReport.contains("Unknown Topic: general"));
        }

        @Test
        @DisplayName("embeds resolved topics and deduplicates GENERAL topic")
        void embedsResolvedTopicsAndDeduplicatesGeneralTopic() {
            ErrorReport.TopicResolver resolver = topic -> Optional.of(
                    DebugBuilder.build("Topic " + topic.key(), dump -> dump.field("Key", topic.key()))
            );

            String rendered = ErrorReport.withTopics(DebugDumpTopic.API, DebugDumpTopic.API, DebugDumpTopic.GENERAL)
                    .field("Extra", "context")
                    .render("test.resolved", "Something broke", new IllegalStateException("boom"), resolver);

            assertTrue(rendered.startsWith("```yaml\n"));
            assertTrue(rendered.contains("Message: Something broke"));
            assertTrue(rendered.contains("Exception: IllegalStateException: boom"));
            assertTrue(rendered.contains("Extra: context"));
            assertTrue(rendered.contains("Topic api:\n  Key: api"));
            assertTrue(rendered.contains("Topic general:\n  Key: general"));

            int firstGeneral = rendered.indexOf("Topic general:");
            int secondGeneral = rendered.indexOf("Topic general:", firstGeneral + 1);
            assertFalse(secondGeneral >= 0, "GENERAL topic should only be attached once");
        }

        @Test
        @DisplayName("deduplicates topics, appends GENERAL last, and isolates throwing providers")
        void deduplicatesTopicsAppendsGeneralLastAndIsolatesFailures() {
            List<DebugDumpTopic> requestedTopics = new ArrayList<>();
            ErrorReport.TopicResolver resolver = topic -> {
                requestedTopics.add(topic);
                return switch (topic) {
                    case API -> Optional.of(DebugBuilder.build("API State", dump -> dump.field("ok", true)));
                    case GENERAL -> Optional.of(DebugBuilder.build("General State", dump -> dump.field("version", "2.0")));
                    case TAX -> throw new IllegalStateException("tax broken");
                    default -> Optional.empty();
                };
            };

            String rendered = ErrorReport.withTopics(DebugDumpTopic.API, DebugDumpTopic.API, DebugDumpTopic.TAX)
                    .render("topics", "Topic test", null, resolver);

            assertEquals(
                    List.of(DebugDumpTopic.API, DebugDumpTopic.TAX, DebugDumpTopic.GENERAL),
                    requestedTopics);

            int firstApi = rendered.indexOf("API State:");
            int lastApi = rendered.lastIndexOf("API State:");
            int taxFailure = rendered.indexOf("Attach Failed (tax): IllegalStateException: tax broken");
            int generalIdx = rendered.indexOf("General State:");

            assertTrue(firstApi > 0);
            assertEquals(firstApi, lastApi, "Duplicate topic must be attached only once");
            assertTrue(taxFailure > firstApi);
            assertTrue(generalIdx > taxFailure, "GENERAL topic must be appended at the end");
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────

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
