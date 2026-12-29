package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;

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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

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
        @ParameterizedTest(name = "raw=\"{0}\" -> {1}")
        @CsvSource(delimiter = '|', nullValues = {"<null>"}, textBlock = """
                <null>          | ALL      |
                ''              | ALL      |
                '   '           | ALL      |
                logs            | TAG      | minecraft:logs
                c:ores          | TAG      | c:ores
                skyblock:bazaar | BAZAAR   |
                skyblock:sword  | CATEGORY | SWORD
                skyblock:Sword  | ALL      |
                INVALID::ID     | ALL      |
                """)
        @DisplayName("parses raw @ItemTag values into typed ItemFilter variants")
        void parsesItemFilterValues(String raw, String expectedKind, String expectedValue) {
            ItemsRepo.ItemFilter parsed = ItemsRepo.ItemFilter.parse(raw);

            switch (expectedKind) {
                case "ALL" -> assertInstanceOf(ItemsRepo.ItemFilter.All.class, parsed);
                case "BAZAAR" -> assertInstanceOf(ItemsRepo.ItemFilter.SkyBlockBazaar.class, parsed);
                case "TAG" -> assertEquals(
                        new ItemsRepo.ItemFilter.VanillaTag(Identifier.parse(expectedValue)),
                        parsed
                );
                case "CATEGORY" -> assertEquals(
                        new ItemsRepo.ItemFilter.SkyBlockCategory(expectedValue),
                        parsed
                );
                default -> fail("Unexpected expectedKind: " + expectedKind);
            }
        }

        @Test
        @DisplayName("uppercases SkyBlock category using Locale.ROOT under Turkish default locale")
        void uppercasesCategoryWithLocaleRoot() {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(Locale.forLanguageTag("tr-TR"));
                assertEquals(
                        new ItemsRepo.ItemFilter.SkyBlockCategory("PICKAXE"),
                        ItemsRepo.ItemFilter.parse("skyblock:pickaxe")
                );
            } finally {
                Locale.setDefault(previous);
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
