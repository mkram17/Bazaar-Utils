package com.github.mkram17.bazaarutils.utils.io;

import com.github.mkram17.bazaarutils.utils.storage.StoragePolicy;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("FileIO, FileIO.Format peers, and StoragePolicy")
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

    @Test
    void retentionPolicyAndCorruptionPolicyEnforceContracts(@TempDir Path dir) throws IOException {
        StoragePolicy.RetentionPolicy.Bounded bounded = StoragePolicy.RetentionPolicy.bounded(12L);
        assertEquals(12, bounded.maxEntriesInt());
        assertThrows(IllegalArgumentException.class, () -> StoragePolicy.RetentionPolicy.bounded(0L));
        assertThrows(IllegalArgumentException.class, () -> StoragePolicy.RetentionPolicy.bounded(Long.MAX_VALUE).maxEntriesInt());

        StoragePolicy policy = StoragePolicy.LAZY_DEFAULT
                .withRetention(bounded)
                .withCorruption(StoragePolicy.CorruptionPolicy.FAIL_FAST);
        assertEquals(StoragePolicy.LoadPolicy.LAZY, policy.load());
        assertEquals(StoragePolicy.CorruptionPolicy.FAIL_FAST, policy.corruption());

        Path badFailFast = dir.resolve("bad-ff.json");
        Files.writeString(badFailFast, "{corrupt", StandardCharsets.UTF_8);
        RuntimeException cause = new RuntimeException("parse boom");
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> StoragePolicy.CorruptionPolicy.FAIL_FAST.recover(badFailFast, cause, () -> "fallback"));
        assertSame(cause, thrown.getCause());
        assertTrue(Files.exists(badFailFast));

        Path badQuarantine = dir.resolve("bad-q.json");
        Files.writeString(badQuarantine, "{corrupt", StandardCharsets.UTF_8);
        String recovered = StoragePolicy.CorruptionPolicy.QUARANTINE.recover(badQuarantine, cause, () -> "fallback");
        assertEquals("fallback", recovered);
        assertFalse(Files.exists(badQuarantine));
        try (var files = Files.list(dir)) {
            assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith("bad-q.json.corrupt-")));
        }
    }
}
