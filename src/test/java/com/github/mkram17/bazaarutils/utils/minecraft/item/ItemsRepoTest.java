package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.utils.LocaleFixture;

import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

@Tag("unit")
@DisplayName("ItemsRepo")
class ItemsRepoTest {

    // ── Lifecycle ─────────────────────────────────────────────────────────

    @BeforeAll
    static void bootstrap() {
        MinecraftTestSupport.bootstrap();
    }

    // ── Tests ─────────────────────────────────────────────────────────────

    @Nested
    @DisplayName("ItemFilter.parse")
    class ItemFilterParsing {
        @ParameterizedTest(name = "{0}")
        @MethodSource("filterCases")
        @DisplayName("parses raw @ItemTag values into typed ItemFilter variants")
        void parsesItemFilterValues(FilterCase testCase) {
            assertEquals(testCase.expected(), ItemsRepo.ItemFilter.parse(testCase.raw()));
        }

        static Stream<FilterCase> filterCases() {
            return Stream.of(
                    new FilterCase("null -> ALL", null, new ItemsRepo.ItemFilter.All()),
                    new FilterCase("empty -> ALL", "", new ItemsRepo.ItemFilter.All()),
                    new FilterCase("blank -> ALL", "   ", new ItemsRepo.ItemFilter.All()),
                    new FilterCase("logs -> minecraft:logs tag", "logs", new ItemsRepo.ItemFilter.VanillaTag(Identifier.parse("minecraft:logs"))),
                    new FilterCase("c:ores -> c:ores tag", "c:ores", new ItemsRepo.ItemFilter.VanillaTag(Identifier.parse("c:ores"))),
                    new FilterCase("skyblock:bazaar -> BAZAAR", "skyblock:bazaar", new ItemsRepo.ItemFilter.SkyBlockBazaar()),
                    new FilterCase("skyblock:sword -> SWORD category", "skyblock:sword", new ItemsRepo.ItemFilter.SkyBlockCategory("SWORD")),
                    new FilterCase("skyblock:Sword -> ALL", "skyblock:Sword", new ItemsRepo.ItemFilter.All()),
                    new FilterCase("INVALID::ID -> ALL", "INVALID::ID", new ItemsRepo.ItemFilter.All())
            );
        }

        record FilterCase(String label, String raw, ItemsRepo.ItemFilter expected) {
            @Override
            public String toString() {
                return label;
            }
        }

        @Test
        @DisplayName("uppercases SkyBlock category using Locale.ROOT under Turkish default locale")
        void uppercasesCategoryWithLocaleRoot() {
            try (LocaleFixture ignored = LocaleFixture.using(Locale.forLanguageTag("tr-TR"))) {
                assertEquals(
                        new ItemsRepo.ItemFilter.SkyBlockCategory("PICKAXE"),
                        ItemsRepo.ItemFilter.parse("skyblock:pickaxe")
                );
            }
        }
    }

    @Nested
    @DisplayName("identify")
    class Identify {
        @Test
        @DisplayName("returns vanilla registry key for plain template")
        void identifiesPlainVanillaTemplate() {
            assertEquals("minecraft:diamond", ItemsRepo.identify(new ItemStackTemplate(Items.DIAMOND)));
        }

        @Test
        @DisplayName("returns SkyBlock id from CUSTOM_DATA when non-empty")
        void identifiesSkyBlockCustomDataId() {
            CompoundTag tag = new CompoundTag();
            tag.putString("id", "HYPERION");
            ItemStackTemplate template = new ItemStackTemplate(
                    Items.IRON_SWORD.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_DATA, CustomData.of(tag))
                            .build()
            );

            assertEquals("HYPERION", ItemsRepo.identify(template));
        }

        @Test
        @DisplayName("falls back to vanilla registry key when CUSTOM_DATA id is missing or empty")
        void fallsBackWhenCustomDataIdMissingOrEmpty() {
            ItemStackTemplate missingId = new ItemStackTemplate(
                    Items.GOLD_INGOT.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_DATA, CustomData.of(new CompoundTag()))
                            .build()
            );

            CompoundTag emptyIdTag = new CompoundTag();
            emptyIdTag.putString("id", "");
            ItemStackTemplate emptyId = new ItemStackTemplate(
                    Items.EMERALD.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_DATA, CustomData.of(emptyIdTag))
                            .build()
            );

            assertEquals("minecraft:gold_ingot", ItemsRepo.identify(missingId));
            assertEquals("minecraft:emerald", ItemsRepo.identify(emptyId));
        }
    }

    @Nested
    @DisplayName("displayName")
    class DisplayNamePrecedence {
        @Test
        @DisplayName("prefers CUSTOM_NAME over ITEM_NAME and translation key fallback")
        void prefersCustomNameOverItemNameAndTranslationKey() {
            Component custom = Component.literal("Custom Blade");
            Component itemName = Component.literal("Named Item");

            ItemStackTemplate bothNames = new ItemStackTemplate(
                    Items.DIAMOND_SWORD.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder()
                            .set(DataComponents.CUSTOM_NAME, custom)
                            .set(DataComponents.ITEM_NAME, itemName)
                            .build()
            );
            ItemStackTemplate onlyItemName = new ItemStackTemplate(
                    Items.DIAMOND_SWORD.builtInRegistryHolder(),
                    1,
                    DataComponentPatch.builder()
                            .set(DataComponents.ITEM_NAME, itemName)
                            .build()
            );
            ItemStackTemplate neitherName = new ItemStackTemplate(Items.DIAMOND_SWORD);

            assertEquals(custom, ItemsRepo.displayName(bothNames));
            assertEquals(itemName, ItemsRepo.displayName(onlyItemName));
            assertEquals(
                    Component.translatable(Items.DIAMOND_SWORD.getDescriptionId()),
                    ItemsRepo.displayName(neitherName)
            );
        }
    }

    @Nested
    @DisplayName("resolveTemplate")
    class ResolveTemplate {
        @ParameterizedTest(name = "id=\"{0}\"")
        @ValueSource(strings = {"INVALID::ID", "minecraft:air", "minecraft:does_not_exist_12345"})
        @DisplayName("returns null for null, empty, invalid, air, and unknown IDs")
        @NullAndEmptySource
        void returnsNullForUnresolvableIds(String rawId) {
            assertNull(ItemsRepo.resolveTemplate(rawId));
        }

        @Test
        @DisplayName("resolves vanilla diamond template and caches the instance across calls")
        void resolvesAndCachesVanillaTemplate() {
            ItemStackTemplate first = ItemsRepo.resolveTemplate("minecraft:diamond");
            ItemStackTemplate second = ItemsRepo.resolveTemplate("minecraft:diamond");

            assertNotNull(first);
            assertEquals(new ItemStackTemplate(Items.DIAMOND), first);
            assertSame(first, second);
        }
    }
}
