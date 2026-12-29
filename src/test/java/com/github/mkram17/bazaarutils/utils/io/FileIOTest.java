package com.github.mkram17.bazaarutils.utils.io;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("FileIO and FileIO.Format peers")
class FileIOTest {
    private record Sample(String name, int count) {
        static final Codec<Sample> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("name").forGetter(Sample::name),
                Codec.INT.fieldOf("count").forGetter(Sample::count)
        ).apply(instance, Sample::new));
    }

    @Test
    void exposesExtensionsMatchingResolutionStrippingAndFromPath() {
        Path dir = Path.of("root");

        assertEquals("json", FileIO.Format.JSON.extension());
        assertEquals(".json", FileIO.Format.JSON.dotExtension());
        assertEquals("json", FileIO.Format.JSON.getSerializedName());
        assertSame(JsonIO.INSTANCE, FileIO.Format.JSON.io());
        assertEquals(dir.resolve("orders.json"), JsonIO.INSTANCE.resolve(dir, "orders"));
        assertTrue(JsonIO.INSTANCE.matches(dir.resolve("orders.json")));
        assertFalse(JsonIO.INSTANCE.matches(dir.resolve("orders.md")));
        assertEquals(Optional.of("orders"), JsonIO.INSTANCE.stripExtension(dir.resolve("orders.json")));
        assertTrue(JsonIO.INSTANCE.stripExtension(dir.resolve("orders.md")).isEmpty());

        assertEquals(Optional.of(FileIO.Format.JSON), FileIO.Format.fromPath(dir.resolve("orders.json")));
        assertEquals(Optional.of(FileIO.Format.MARKDOWN), FileIO.Format.fromPath(dir.resolve("report.md")));
        assertEquals(Optional.of(FileIO.Format.YAML), FileIO.Format.fromPath(dir.resolve("dump.yaml")));
        assertTrue(FileIO.Format.fromPath(dir.resolve("notes.txt")).isEmpty());

        assertEquals("md", FileIO.Format.MARKDOWN.extension());
        assertSame(MarkdownIO.INSTANCE, FileIO.Format.MARKDOWN.io());
        assertEquals("yaml", FileIO.Format.YAML.extension());
        assertSame(YamlIO.INSTANCE, FileIO.Format.YAML.io());
    }

    @Test
    void encodesPrettyJsonAndFencesMarkdownSafely(@TempDir Path dir) throws IOException {
        String pretty = JsonIO.encodePretty(Sample.CODEC, new Sample("mithril", 42));
        assertTrue(pretty.contains("\n"));
        assertTrue(pretty.contains("\"name\": \"mithril\""));
        assertTrue(pretty.contains("\"count\": 42"));

        String fenced = MarkdownIO.fence(FileIO.Format.YAML, "key: before ``` after");
        assertEquals("```yaml\nkey: before ``\u200B` after\n```", fenced);

        Path mdFile = MarkdownIO.INSTANCE.resolve(dir, "report");
        MarkdownIO.INSTANCE.writeFencedAtomic(mdFile, FileIO.Format.YAML, "ok: true");
        assertEquals(Optional.of("```yaml\nok: true\n```"), MarkdownIO.INSTANCE.readString(mdFile));
    }

    @Test
    void formatsAndPersistsYaml(@TempDir Path dir) throws IOException {
        StringBuilder yaml = YamlIO.beginHeader("Title");
        YamlIO.appendKeyValue(yaml, 0, "Key", "val");
        YamlIO.appendSectionHeader(yaml, 0, "Items");
        YamlIO.appendListItem(yaml, 1, "one");

        String expected = """
                # Title
                Key: val
                Items:
                  - one""";
        assertEquals(expected, yaml.toString());

        Path yamlFile = YamlIO.INSTANCE.resolve(dir, "sample");
        YamlIO.INSTANCE.writeAtomic(yamlFile, expected);
        assertEquals(Optional.of(expected), YamlIO.INSTANCE.readString(yamlFile));
        assertTrue(YamlIO.INSTANCE.readString(dir.resolve("missing.yaml")).isEmpty());
    }

    @Nested
    @DisplayName("Atomic writes and moves")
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

        @Test
        void ensureDirectoryAndMoveAtomicWorkWithReplaceSemantics(@TempDir Path dir) throws IOException {
            Path nested = dir.resolve("a/b/c");
            FileIO.ensureDirectory(nested);
            assertTrue(Files.isDirectory(nested));

            Path src = nested.resolve("src.txt");
            Path dst = nested.resolve("dst.txt");
            Files.writeString(src, "hello", StandardCharsets.UTF_8);
            FileIO.moveAtomic(src, dst, true);
            assertFalse(Files.exists(src));
            assertEquals("hello", Files.readString(dst, StandardCharsets.UTF_8));

            Path src2 = nested.resolve("src2.txt");
            Files.writeString(src2, "updated", StandardCharsets.UTF_8);
            FileIO.moveAtomic(src2, dst, true);
            assertEquals("updated", Files.readString(dst, StandardCharsets.UTF_8));
        }
    }
}
