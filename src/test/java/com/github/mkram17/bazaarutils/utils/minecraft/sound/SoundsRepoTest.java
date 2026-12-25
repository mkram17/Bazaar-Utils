package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.sound.SoundManagerFixture;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@Tag("unit")
@DisplayName("SoundsRepo")
class SoundsRepoTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SoundFilter parsing and matching")
    class SoundFilters {
        @Test
        @DisplayName("parses null, empty, or blank filter arrays as All")
        void parsesEmptyAsAll() {
            assertInstanceOf(SoundsRepo.SoundFilter.All.class, SoundsRepo.SoundFilter.parse((String[]) null));
            assertInstanceOf(SoundsRepo.SoundFilter.All.class, SoundsRepo.SoundFilter.parse());
            assertInstanceOf(SoundsRepo.SoundFilter.All.class, SoundsRepo.SoundFilter.parse("", "   ", null));
        }

        @Test
        @DisplayName("parses path prefix with trailing-dot trimming and segment-bounded matching")
        void parsesSegmentBoundedPrefix() {
            SoundsRepo.SoundFilter filter = SoundsRepo.SoundFilter.parse("  UI...  ");
            SoundsRepo.SoundFilter.Prefix prefix = assertInstanceOf(SoundsRepo.SoundFilter.Prefix.class, filter);
            assertEquals("ui", prefix.pathPrefix());

            assertTrue(filter.matches(Identifier.withDefaultNamespace("ui")));
            assertTrue(filter.matches(Identifier.withDefaultNamespace("ui.button.click")));
            assertTrue(filter.matches(Identifier.fromNamespaceAndPath("bazaarutils", "ui.ping")));
            assertFalse(filter.matches(Identifier.withDefaultNamespace("ui_extra.click")));
            assertFalse(filter.matches(Identifier.withDefaultNamespace("block.note_block.pling")));
        }

        @Test
        @DisplayName("parses namespace wildcards with empty path or '*'")
        void parsesNamespaceWildcards() {
            SoundsRepo.SoundFilter emptyPath = SoundsRepo.SoundFilter.parse("bazaarutils:");
            SoundsRepo.SoundFilter starPath = SoundsRepo.SoundFilter.parse("bazaarutils:*");

            assertEquals(new SoundsRepo.SoundFilter.Namespace("bazaarutils"), emptyPath);
            assertEquals(new SoundsRepo.SoundFilter.Namespace("bazaarutils"), starPath);
            assertTrue(emptyPath.matches(Identifier.fromNamespaceAndPath("bazaarutils", "any.sound")));
            assertFalse(emptyPath.matches(Identifier.withDefaultNamespace("ui.button.click")));
        }

        @Test
        @DisplayName("parses namespaced prefix and enforces both namespace and segment boundary")
        void parsesNamespacedPrefix() {
            SoundsRepo.SoundFilter filter = SoundsRepo.SoundFilter.parse("minecraft:block.note_block.");
            SoundsRepo.SoundFilter.NamespacedPrefix parsed =
                    assertInstanceOf(SoundsRepo.SoundFilter.NamespacedPrefix.class, filter);
            assertEquals("minecraft", parsed.namespace());
            assertEquals("block.note_block", parsed.pathPrefix());

            assertTrue(filter.matches(Identifier.withDefaultNamespace("block.note_block.pling")));
            assertTrue(filter.matches(Identifier.withDefaultNamespace("block.note_block")));
            assertFalse(filter.matches(Identifier.withDefaultNamespace("block.note_block_extra.pling")));
            assertFalse(filter.matches(Identifier.fromNamespaceAndPath("bazaarutils", "block.note_block.pling")));
        }

        @Test
        @DisplayName("combines multiple valid filters into AnyOf")
        void combinesMultipleFiltersIntoAnyOf() {
            SoundsRepo.SoundFilter filter = SoundsRepo.SoundFilter.parse("ui", "bazaarutils:");
            SoundsRepo.SoundFilter.AnyOf anyOf = assertInstanceOf(SoundsRepo.SoundFilter.AnyOf.class, filter);
            assertEquals(2, anyOf.filters().size());

            assertTrue(filter.matches(Identifier.withDefaultNamespace("ui.button.click")));
            assertTrue(filter.matches(Identifier.fromNamespaceAndPath("bazaarutils", "alert")));
            assertFalse(filter.matches(Identifier.withDefaultNamespace("block.anvil.land")));
        }

        @Test
        @DisplayName("skips invalid tokens and bare '*' while preserving valid sibling filters")
        void skipsInvalidTokens() {
            assertInstanceOf(
                    SoundsRepo.SoundFilter.All.class,
                    SoundsRepo.SoundFilter.parse("BAD!NS:foo", "minecraft:bad path", "*")
            );

            SoundsRepo.SoundFilter mixed = SoundsRepo.SoundFilter.parse("*", "minecraft:bad path", "ui");
            assertEquals(new SoundsRepo.SoundFilter.Prefix("ui"), mixed);
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("Identifier helpers")
    class IdentifierHelpers {
        @Test
        @DisplayName("formats Identifier and SoundEvent and returns empty string for null")
        void identifyFormatsOrReturnsEmpty() {
            Identifier clickId = SoundEvents.UI_BUTTON_CLICK.value().location();

            assertEquals("", SoundsRepo.identify((Identifier) null));
            assertEquals("", SoundsRepo.identify((SoundEvent) null));
            assertEquals("minecraft:ui.button.click", SoundsRepo.identify(clickId));
            assertEquals("minecraft:ui.button.click", SoundsRepo.identify(SoundEvents.UI_BUTTON_CLICK.value()));
        }
    }

    @Nested
    @DisplayName("Snapshot, caching, and fallback")
    class SnapshotAndCaching {
        @Test
        @DisplayName("filters empty sound sentinels, sorts by canonical ID, and attaches subtitles")
        void buildsSortedSoundManagerSnapshot() {
            Identifier chime = Identifier.fromNamespaceAndPath("bazaarutils", "alert.chime");
            Identifier pling = Identifier.withDefaultNamespace("block.note_block.pling");
            Identifier click = Identifier.withDefaultNamespace("ui.button.click");

            try (var sounds = new SoundManagerFixture()) {
                sounds.setAvailable(
                        click,
                        SoundManager.EMPTY_SOUND_LOCATION,
                        SoundManager.INTENTIONALLY_EMPTY_SOUND_LOCATION,
                        pling,
                        chime
                );
                sounds.withSubtitle(pling, Component.literal("Note Block plays"));

                List<SoundEntry> entries = SoundsRepo.getEntries();
                assertEquals(List.of(chime, pling, click), entries.stream().map(SoundEntry::id).toList());
                assertEquals(Component.literal("Note Block plays"), entries.get(1).subtitle());

                List<SoundEntry> filtered = SoundsRepo.getEntries("bazaarutils:", "ui");
                assertEquals(List.of(chime, click), filtered.stream().map(SoundEntry::id).toList());
            }
        }

        @Test
        @DisplayName("reuses snapshot when SoundManager, count, Language, and sample events are unchanged")
        void reusesUnchangedSnapshot() {
            Identifier alpha = Identifier.fromNamespaceAndPath("bazaarutils", "alpha");

            try (var sounds = new SoundManagerFixture()) {
                sounds.setAvailable(alpha);
                sounds.withSubtitle(alpha, Component.literal("Alpha"));

                List<SoundEntry> first = SoundsRepo.getEntries();
                List<SoundEntry> second = SoundsRepo.getEntries();

                assertSame(first, second);
                // Once for entry build + once for sample capture + once for cache validation on second call.
                verify(sounds.soundManager(), times(3)).getSoundEvent(alpha);
            }
        }

        @Test
        @DisplayName("invalidates snapshot on sample event swap, count change, or Language swap")
        void invalidatesSnapshotOnRealReloadSignals() {
            Identifier alpha = Identifier.fromNamespaceAndPath("bazaarutils", "alpha");
            Identifier beta = Identifier.fromNamespaceAndPath("bazaarutils", "beta");

            try (var sounds = new SoundManagerFixture()) {
                sounds.setAvailable(alpha);
                sounds.withSubtitle(alpha, Component.literal("Initial"));

                List<SoundEntry> initial = SoundsRepo.getEntries();
                assertEquals(Component.literal("Initial"), initial.getFirst().subtitle());

                // 1. Sample WeighedSoundEvents identity change (resource-pack reload keeping count equal)
                WeighedSoundEvents reloaded = sounds.withSubtitle(alpha, Component.literal("Reloaded"));
                sounds.setSoundEvent(alpha, reloaded);
                List<SoundEntry> afterPackReload = SoundsRepo.getEntries();
                assertNotSame(initial, afterPackReload);
                assertEquals(Component.literal("Reloaded"), afterPackReload.getFirst().subtitle());

                // 2. Available count change
                sounds.setAvailable(alpha, beta);
                List<SoundEntry> afterCountChange = SoundsRepo.getEntries();
                assertEquals(2, afterCountChange.size());

                // 3. Language instance swap
                Language swappedLanguage = mock(Language.class);
                try (MockedStatic<Language> languageStatic = mockStatic(Language.class, Mockito.withSettings().strictness(Strictness.LENIENT))) {
                    languageStatic.when(Language::getInstance).thenReturn(swappedLanguage);
                    List<SoundEntry> afterLangSwap = SoundsRepo.getEntries();
                    assertNotSame(afterCountChange, afterLangSwap);
                }
            }
        }

        @Test
        @DisplayName("falls back to BuiltInRegistries.SOUND_EVENT when SoundManager is unavailable")
        void fallsBackToBuiltInRegistryWhenSoundManagerUnavailable() {
            try (var sounds = new SoundManagerFixture()) {
                sounds.detachSoundManager();

                List<SoundEntry> entries = SoundsRepo.getEntries();
                assertFalse(entries.isEmpty());
                assertEquals(BuiltInRegistries.SOUND_EVENT.keySet().size(), entries.size());
                assertNotNull(SoundsRepo.findEntry("ui.button.click"));
            }
        }

        @Test
        @DisplayName("resolves SoundManager entries and registry fallback while findEntry() checks active snapshot")
        void resolveAndFindEntryHandleActiveSnapshotAndRegistryFallback() {
            Identifier custom = Identifier.fromNamespaceAndPath("bazaarutils", "custom.tone");
            Identifier builtin = SoundEvents.UI_BUTTON_CLICK.value().location();

            try (var sounds = new SoundManagerFixture()) {
                sounds.setAvailable(custom);

                assertNull(SoundsRepo.resolve(null));
                assertNull(SoundsRepo.resolve("   "));
                assertNull(SoundsRepo.resolve("not a valid id!"));
                assertNull(SoundsRepo.resolve("bazaarutils:missing"));

                assertEquals(custom, SoundsRepo.resolve("  bazaarutils:custom.tone  "));
                assertNotNull(SoundsRepo.findEntry("bazaarutils:custom.tone"));

                // Built-in registry sound resolves even when absent from the active SoundManager snapshot,
                // while findEntry() only returns entries indexed in the active snapshot.
                assertEquals(builtin, SoundsRepo.resolve("ui.button.click"));
                assertNull(SoundsRepo.findEntry("ui.button.click"));
            }
        }
    }
}
