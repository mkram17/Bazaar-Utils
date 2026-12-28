package com.github.mkram17.bazaarutils.utils.minecraft.sound;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.assertions.LangAssertions;
import com.github.mkram17.bazaarutils.testsupport.utils.minecraft.sound.SoundManagerFixture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("Sound domain API")
class SoundDomainTest {
    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("AudioSource")
    class AudioSources {
        @Test
        @DisplayName("mirrors every vanilla SoundSource one-to-one")
        void mirrorsVanillaSoundSources() {
            EnumSet<SoundSource> mapped = EnumSet.noneOf(SoundSource.class);
            for (AudioSource source : AudioSource.values()) {
                assertNotNull(source.vanilla());
                assertTrue(mapped.add(source.vanilla()), () -> "Duplicate vanilla mapping for " + source);
            }

            assertEquals(11, AudioSource.values().length);
            assertEquals(Set.copyOf(Arrays.asList(SoundSource.values())), mapped);
        }

        @Test
        @DisplayName("builds consistent translation and tooltip keys")
        void buildsTranslationAndTooltipKeys() {
            for (AudioSource source : AudioSource.values()) {
                String prefix = "bazaarutils.sound.source." + source.name().toLowerCase(Locale.ROOT);
                assertEquals(prefix + ".label", source.getTranslationKey());
                assertEquals(Component.translatable(prefix + ".hint"), source.getTooltip());
            }
        }

        @Test
        @DisplayName("defines en_us.json5 entries for every AudioSource and selector constant")
        void enUsLangContainsAllAudioSourceAndSelectorKeys() {
            LangAssertions.assertResolvesEnum(AudioSource.class);
            LangAssertions.assertHasAllKeys(
                    "bazaarutils.ui.selector.search",
                    "bazaarutils.ui.selector.select",
                    "bazaarutils.ui.selector.no_results",
                    "bazaarutils.ui.selector.preview_sound",
                    "bazaarutils.ui.selector.stop_preview"
            );
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SoundRef")
    class SoundRefs {
        @ParameterizedTest(name = "raw=\"{0}\" -> SILENT")
        @NullAndEmptySource
        @ValueSource(strings = {" ", "\t\n"})
        @DisplayName("returns SILENT singleton for null or blank strings")
        void ofStringReturnsSilentForBlank(String raw) {
            assertSame(SoundRef.SILENT, SoundRef.of(raw));
            assertSame(SoundRef.SILENT, SoundRef.silent());
        }

        @Test
        @DisplayName("wraps non-blank strings in ById")
        void ofStringWrapsNonBlank() {
            SoundRef.ById byId = assertInstanceOf(SoundRef.ById.class, SoundRef.of("minecraft:ui.button.click"));
            assertEquals("minecraft:ui.button.click", byId.rawId().get());
        }

        @Test
        @DisplayName("wraps Identifier, SoundEvent, and Holder in Direct")
        void ofDirectFactories() {
            Identifier clickId = SoundEvents.UI_BUTTON_CLICK.value().location();

            assertEquals(new SoundRef.Direct(clickId), SoundRef.of(clickId));
            assertEquals(new SoundRef.Direct(clickId), SoundRef.of(SoundEvents.UI_BUTTON_CLICK.value()));
            assertEquals(new SoundRef.Direct(clickId), SoundRef.of(SoundEvents.UI_BUTTON_CLICK));
        }

        @Test
        @DisplayName("evaluates Supplier-backed ById lazily")
        void ofSupplierIsLazy() {
            AtomicReference<String> current = new AtomicReference<>("ui.button.click");
            SoundRef.ById ref = assertInstanceOf(SoundRef.ById.class, SoundRef.of(current::get));
            assertEquals("ui.button.click", ref.rawId().get());

            current.set("block.note_block.pling");
            assertEquals("block.note_block.pling", ref.rawId().get());
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SoundCue")
    class SoundCues {
        @Test
        @DisplayName("normalizes non-finite values to defaults and clamps negative values to zero")
        void normalizesVolumeAndPitch() {
            Identifier id = Identifier.withDefaultNamespace("ui.button.click");

            SoundCue nanAndInf = SoundCue.of(SoundRef.of(id), AudioSource.UI, Float.NaN, Float.POSITIVE_INFINITY);
            assertEquals(SoundHolder.DEFAULT_VOLUME, nanAndInf.volume());
            assertEquals(SoundHolder.DEFAULT_PITCH, nanAndInf.pitch());

            SoundCue negInf = SoundCue.of(SoundRef.of(id), AudioSource.UI, Float.NEGATIVE_INFINITY, Float.NaN);
            assertEquals(SoundHolder.DEFAULT_VOLUME, negInf.volume());
            assertEquals(SoundHolder.DEFAULT_PITCH, negInf.pitch());

            SoundCue negative = SoundCue.of(SoundRef.of(id), AudioSource.UI, -0.75f, -2.0f);
            assertEquals(0.0f, negative.volume());
            assertEquals(0.0f, negative.pitch());
        }

        @Test
        @DisplayName("populates expected defaults from ui() and silent() factories")
        void factoriesPopulateExpectedFields() {
            Identifier id = Identifier.withDefaultNamespace("entity.experience_orb.pickup");

            SoundCue silent = SoundCue.silent();
            assertSame(SoundRef.SILENT, silent.getSoundRef());
            assertEquals(SoundHolder.DEFAULT_SOURCE, silent.getAudioSource());
            assertEquals(0.0f, silent.getSoundVolume());
            assertEquals(SoundHolder.DEFAULT_PITCH, silent.getSoundPitch());

            SoundCue uiFromHolder = SoundCue.ui(SoundEvents.UI_BUTTON_CLICK, 0.5f);
            assertEquals(AudioSource.UI, uiFromHolder.getAudioSource());
            assertEquals(0.5f, uiFromHolder.getSoundVolume());
            assertEquals(SoundHolder.DEFAULT_PITCH, uiFromHolder.getSoundPitch());

            SoundCue uiFromId = SoundCue.ui(id, 0.8f, 1.5f);
            assertEquals(new SoundRef.Direct(id), uiFromId.getSoundRef());
            assertEquals(AudioSource.UI, uiFromId.getAudioSource());
            assertEquals(0.8f, uiFromId.getSoundVolume());
            assertEquals(1.5f, uiFromId.getSoundPitch());
        }

        @Test
        @DisplayName("formats Silent, Direct, and ById cues with Locale.ROOT in describe()")
        void describeFormatsAllRefKinds() {
            assertEquals(
                    "SoundCue[<silent>, source=AMBIENT, vol=0.00, pitch=1.00]",
                    SoundCue.silent().describe()
            );

            Identifier id = Identifier.withDefaultNamespace("ui.button.click");
            assertEquals(
                    "SoundCue[minecraft:ui.button.click, source=UI, vol=0.25, pitch=1.50]",
                    SoundCue.ui(id, 0.25f, 1.5f).describe()
            );

            AtomicReference<String> dynamic = new AtomicReference<>("block.note_block.pling");
            SoundCue byIdCue = SoundCue.of(SoundRef.of(dynamic::get), AudioSource.MASTER, 1.0f, 0.75f);
            assertEquals(
                    "SoundCue[block.note_block.pling, source=MASTER, vol=1.00, pitch=0.75]",
                    byIdCue.describe()
            );

            dynamic.set(null);
            assertEquals(
                    "SoundCue[null, source=MASTER, vol=1.00, pitch=0.75]",
                    byIdCue.describe()
            );
        }
    }

    @Nested
    @DisplayName("SoundHolder")
    class SoundHolders {
        @Test
        @DisplayName("exposes documented default source, volume, pitch, and fallback sound")
        void exposesDefaults() {
            SoundHolder holder = () -> SoundRef.SILENT;
            assertEquals(AudioSource.AMBIENT, holder.getAudioSource());
            assertEquals(0.25f, holder.getSoundVolume());
            assertEquals(1.0f, holder.getSoundPitch());
            assertEquals(SoundEvents.UI_BUTTON_CLICK.value().location(), SoundHolder.DEFAULT_SOUND);
        }

        @Test
        @DisplayName("returns empty from resolveSound() for null ref, Silent, or blank ById")
        void resolveSoundReturnsEmptyForSilentVariants() {
            SoundHolder nullRef = () -> null;
            SoundHolder silentRef = SoundRef::silent;
            SoundHolder blankById = () -> SoundRef.of(() -> "   ");
            SoundHolder nullById = () -> SoundRef.of(() -> null);

            assertEquals(Optional.empty(), nullRef.resolveSound());
            assertEquals(Optional.empty(), silentRef.resolveSound());
            assertEquals(Optional.empty(), blankById.resolveSound());
            assertEquals(Optional.empty(), nullById.resolveSound());
        }

        @Test
        @DisplayName("returns Direct identifier without repository lookup")
        void resolveSoundReturnsDirectId() {
            Identifier custom = Identifier.fromNamespaceAndPath("bazaarutils", "unregistered_direct");
            SoundHolder direct = () -> SoundRef.of(custom);

            assertEquals(Optional.of(custom), direct.resolveSound());
        }

        @Test
        @DisplayName("resolves known ById and falls back to DEFAULT_SOUND when unknown")
        void resolveSoundResolvesByIdOrFallsBackToDefault() {
            Identifier custom = Identifier.fromNamespaceAndPath("bazaarutils", "custom.chime");
            try (var sounds = new SoundManagerFixture()) {
                sounds.setAvailable(custom);

                SoundHolder known = () -> SoundRef.of("bazaarutils:custom.chime");
                SoundHolder unknown = () -> SoundRef.of("bazaarutils:does.not.exist");

                assertEquals(Optional.of(custom), known.resolveSound());
                assertEquals(Optional.of(SoundHolder.DEFAULT_SOUND), unknown.resolveSound());
            }
        }
    }

    @Nested
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    @DisplayName("SoundEntry")
    class SoundEntries {
        @Test
        @DisplayName("splits vanilla dotted paths into category and short label")
        void splitsVanillaDottedPath() {
            Identifier id = Identifier.withDefaultNamespace("block.note_block.pling");
            SoundEntry entry = SoundEntry.of(id, null);

            assertEquals("minecraft:block.note_block.pling", entry.canonicalId());
            assertEquals("block.note_block.pling", entry.displayLabel());
            assertEquals("block", entry.categoryKey());
            assertEquals("Block", entry.categoryLabel());
            assertEquals("note_block.pling", entry.shortLabel());
            assertNull(entry.subtitle());
            assertEquals("minecraft:block.note_block.pling", entry.searchText());
        }

        @ParameterizedTest(name = "path=\"{0}\" -> category=other")
        @ValueSource(strings = {"ping", ".leading", "trailing."})
        @DisplayName("routes vanilla paths without an interior dot into the 'other' category")
        void routesVanillaUndottedPathToOther(String path) {
            Identifier id = Identifier.withDefaultNamespace(path);
            SoundEntry entry = SoundEntry.of(id, null);

            assertEquals(path, entry.displayLabel());
            assertEquals("other", entry.categoryKey());
            assertEquals("Other", entry.categoryLabel());
            assertEquals(path, entry.shortLabel());
        }

        @Test
        @DisplayName("groups non-vanilla sounds by namespace and preserves full canonical display label")
        void groupsNonVanillaByNamespace() {
            Identifier id = Identifier.fromNamespaceAndPath("bazaar_utils", "order.filled");
            SoundEntry entry = SoundEntry.of(id, null);

            assertEquals("bazaar_utils:order.filled", entry.canonicalId());
            assertEquals("bazaar_utils:order.filled", entry.displayLabel());
            assertEquals("bazaar_utils", entry.categoryKey());
            assertEquals("Bazaar Utils", entry.categoryLabel());
            assertEquals("order.filled", entry.shortLabel());
        }

        @ParameterizedTest(name = "{0} -> \"{1}\"")
        @DisplayName("formats category labels with UI acronym and Title Case segments")
        @CsvSource(delimiter = '|', value = {
                "minecraft:ui.button.click | UI",
                "my_ui-fx:alert            | My UI Fx",
                "ambient_sound:cave        | Ambient Sound"
        })
        void formatsCategoryLabels(String rawId, String expectedLabel) {
            SoundEntry entry = SoundEntry.of(Identifier.parse(rawId), null);
            assertEquals(expectedLabel, entry.categoryLabel());
        }

        @Test
        @DisplayName("strips formatting codes from subtitle and indexes both canonical ID and subtitle")
        void stripsSubtitleFormattingAndMatchesQueries() {
            Identifier id = Identifier.withDefaultNamespace("entity.experience_orb.pickup");
            Component subtitle = Component.literal("§aExperience §lGained");
            SoundEntry entry = SoundEntry.of(id, subtitle);

            assertEquals(subtitle, entry.subtitle());
            assertEquals("minecraft:entity.experience_orb.pickup experience gained", entry.searchText());
            assertTrue(entry.matchesQuery(""));
            assertTrue(entry.matchesQuery("experience_orb"));
            assertTrue(entry.matchesQuery("experience gained"));
            assertFalse(entry.matchesQuery("§a"));
            assertFalse(entry.matchesQuery("anvil"));
        }

        @Test
        @DisplayName("omits blank subtitle from searchText")
        void omitsBlankSubtitleFromSearchText() {
            Identifier id = Identifier.withDefaultNamespace("ui.button.click");
            SoundEntry entry = SoundEntry.of(id, Component.literal("   "));

            assertEquals("minecraft:ui.button.click", entry.searchText());
        }
    }
}
