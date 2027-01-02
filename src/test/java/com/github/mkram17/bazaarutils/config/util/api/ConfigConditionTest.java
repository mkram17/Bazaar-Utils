package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ItemTag;
import com.github.mkram17.bazaarutils.config.util.api.annotations.SoundTag;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AllOf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AnyOf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.ConfigCondition;
import com.github.mkram17.bazaarutils.config.util.api.conditions.FieldEquals;
import com.github.mkram17.bazaarutils.config.util.api.conditions.MethodEquals;
import com.github.mkram17.bazaarutils.config.util.api.conditions.Not;
import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.testsupport.config.BUConfigFixture;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundsRepo;

import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryData;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.api.types.options.TranslatableValue;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("ConfigCondition and custom config API")
class ConfigConditionTest {

    @Nested
    @DisplayName("Lattice and composition")
    class LatticeAndComposition {

        @Test
        @DisplayName("TOP and BOTTOM satisfy identity, negation, and empty fold laws")
        void latticeIdentitiesAndEmptyFolds() {
            Optional<Object> owner = Optional.empty();
            assertTrue(ConfigCondition.TOP.shouldShow(owner));
            assertFalse(ConfigCondition.BOTTOM.shouldShow(owner));

            assertFalse(ConfigCondition.TOP.negate().shouldShow(owner));
            assertTrue(ConfigCondition.BOTTOM.negate().shouldShow(owner));

            assertTrue(ConfigCondition.all().shouldShow(owner));
            assertFalse(ConfigCondition.any().shouldShow(owner));

            assertTrue(ConfigCondition.all(AlwaysTrue.class, AlwaysTrue.class).shouldShow(owner));
            assertFalse(ConfigCondition.all(AlwaysTrue.class, AlwaysFalse.class).shouldShow(owner));

            assertTrue(ConfigCondition.any(AlwaysFalse.class, AlwaysTrue.class).shouldShow(owner));
            assertFalse(ConfigCondition.any(AlwaysFalse.class, AlwaysFalse.class).shouldShow(owner));
        }

        @Test
        @DisplayName("and/or short-circuit evaluation of right-hand operand")
        void shortCircuitsRhsEvaluation() {
            AtomicInteger rhsCalls = new AtomicInteger();
            ConfigCondition rhs = instance -> {
                rhsCalls.incrementAndGet();
                return true;
            };

            assertFalse(ConfigCondition.BOTTOM.and(rhs).shouldShow(Optional.empty()));
            assertEquals(0, rhsCalls.get());

            assertTrue(ConfigCondition.TOP.or(rhs).shouldShow(Optional.empty()));
            assertEquals(0, rhsCalls.get());

            assertTrue(ConfigCondition.TOP.and(rhs).shouldShow(Optional.empty()));
            assertEquals(1, rhsCalls.get());

            assertTrue(ConfigCondition.BOTTOM.or(rhs).shouldShow(Optional.empty()));
            assertEquals(2, rhsCalls.get());
        }

        @Test
        @DisplayName("ConfigCondition.of fails open when constructor is missing or throws")
        void configConditionOfFailsOpen() {
            assertTrue(ConfigCondition.of(NoDefaultCtor.class).shouldShow(Optional.empty()));
            assertTrue(ConfigCondition.of(ThrowingCtor.class).shouldShow(Optional.empty()));
        }
    }

    @Nested
    @DisplayName("Combinators")
    class Combinators {

        @Test
        @DisplayName("AllOf, AnyOf, and Not delegate according to boolean combinator semantics")
        void allOfAnyOfAndNot() {
            Optional<Object> empty = Optional.empty();
            assertTrue(new AllOfTrue().shouldShow(empty));
            assertFalse(new AllOfMixed().shouldShow(empty));
            assertTrue(new AllOfEmpty().shouldShow(empty));

            assertTrue(new AnyOfMixed().shouldShow(empty));
            assertFalse(new AnyOfFalse().shouldShow(empty));
            assertFalse(new AnyOfEmpty().shouldShow(empty));

            assertFalse(new NotTrue().shouldShow(empty));
            assertTrue(new NotFalse().shouldShow(empty));
        }
    }

    @Nested
    @DisplayName("FieldEquals")
    class FieldEqualsConditions {

        @Test
        @DisplayName("compares matching, mismatching, null, and inherited fields; fails open when absent or missing")
        void fieldEqualsSemantics() {
            SubOwner matching = new SubOwner("alpha", "base-value");
            SubOwner withNull = new SubOwner(null, "base-value");

            assertTrue(new FieldEquals<>("mode", "alpha").shouldShow(Optional.of(matching)));
            assertFalse(new FieldEquals<>("mode", "beta").shouldShow(Optional.of(matching)));

            assertTrue(new FieldEquals<>("mode", null).shouldShow(Optional.of(withNull)));
            assertFalse(new FieldEquals<>("mode", null).shouldShow(Optional.of(matching)));
            assertFalse(new FieldEquals<>("mode", "alpha").shouldShow(Optional.of(withNull)));

            assertTrue(new FieldEquals<>("baseTag", "base-value").shouldShow(Optional.of(matching)));
            assertFalse(new FieldEquals<>("baseTag", "other").shouldShow(Optional.of(matching)));

            assertTrue(new FieldEquals<>("mode", "alpha").shouldShow(Optional.empty()));
            assertTrue(new FieldEquals<>("doesNotExist", "alpha").shouldShow(Optional.of(matching)));
        }
    }

    @Nested
    @DisplayName("MethodEquals")
    class MethodEqualsConditions {

        @Test
        @DisplayName("returns false when accessor returns null and expected is non-null (regression guard)")
        void nullAccessorReturnWithNonNullExpectedReturnsFalse() {
            SubOwner withNull = new SubOwner(null, "base-value");
            MethodEquals<SubOwner, String> condition = new MethodEquals<>(SubOwner.class, SubOwner::mode, "alpha");

            assertFalse(condition.shouldShow(Optional.of(withNull)));
        }

        @Test
        @DisplayName("handles matching, mismatching, null/null, empty owner, and wrong runtime type")
        void methodEqualsSemantics() {
            SubOwner matching = new SubOwner("alpha", "base-value");
            SubOwner withNull = new SubOwner(null, "base-value");

            assertTrue(new MethodEquals<>(SubOwner.class, SubOwner::mode, "alpha").shouldShow(Optional.of(matching)));
            assertFalse(new MethodEquals<>(SubOwner.class, SubOwner::mode, "beta").shouldShow(Optional.of(matching)));
            assertTrue(new MethodEquals<>(SubOwner.class, SubOwner::mode, null).shouldShow(Optional.of(withNull)));
            assertFalse(new MethodEquals<>(SubOwner.class, SubOwner::mode, null).shouldShow(Optional.of(matching)));

            assertTrue(new MethodEquals<>(SubOwner.class, SubOwner::mode, "alpha").shouldShow(Optional.empty()));
            assertTrue(new MethodEquals<>(SubOwner.class, SubOwner::mode, "alpha").shouldShow(Optional.of("wrong-type")));
        }
    }

    @Nested
    @DisplayName("AdvancedConfigurationMode")
    class AdvancedConfigurationModeCondition {
        @RegisterExtension
        final BUConfigFixture config = BUConfigFixture.extension();

        @Test
        @DisplayName("reads BUConfig.ADVANCED_CONFIGURATION_TOGGLE")
        void readsAdvancedConfigurationToggle() {
            AdvancedConfigurationMode condition = new AdvancedConfigurationMode();

            config.setAdvancedMode(false);
            assertFalse(condition.shouldShow(Optional.empty()));

            config.setAdvancedMode(true);
            assertTrue(condition.shouldShow(Optional.empty()));
        }
    }

    @Nested
    @DisplayName("ConfigElementFieldStore and ConfigEntryFields")
    class FieldStoreAndEntryFields {

        @Test
        @DisplayName("ConfigElementFieldStore keys by identity equality and returns empty when absent")
        void fieldStoreUsesIdentityEquality() throws Exception {
            Field field = SampleFields.class.getDeclaredField("plainString");
            String keyA = new String("same-value");
            String keyB = new String("same-value");
            Object owner = new Object();

            ConfigElementFieldStore.put(keyA, field, Optional.of(owner));

            assertEquals(Optional.of(new ConfigElementFieldStore.Context(field, Optional.of(owner))),
                    ConfigElementFieldStore.get(keyA));
            assertEquals(Optional.empty(), ConfigElementFieldStore.get(keyB));
        }

        @Test
        @DisplayName("ConfigEntryFields.resolveField prefers field-backed entry over ConfigElementFieldStore")
        void resolveFieldPrefersFieldBackedEntry() throws Exception {
            Field backedField = SampleFields.class.getDeclaredField("taggedItem");
            Field storedField = SampleFields.class.getDeclaredField("plainString");

            ResourcefulConfigFieldBackedValueEntry backed = Mockito.mock(ResourcefulConfigFieldBackedValueEntry.class);
            Mockito.when(backed.field()).thenReturn(backedField);
            ConfigElementFieldStore.put(backed, storedField, Optional.empty());

            ResourcefulConfigEntryElement backedElement = entryElement("backed", backed);
            assertSame(backedField, ConfigEntryFields.resolveField(backedElement));

            ResourcefulConfigValueEntry storedOnly = Mockito.mock(ResourcefulConfigValueEntry.class);
            ConfigElementFieldStore.put(storedOnly, storedField, Optional.empty());
            assertSame(storedField, ConfigEntryFields.resolveField(entryElement("stored", storedOnly)));

            ResourcefulConfigValueEntry unmapped = Mockito.mock(ResourcefulConfigValueEntry.class);
            assertNull(ConfigEntryFields.resolveField(entryElement("unmapped", unmapped)));
        }
    }

    @Nested
    @DisplayName("Custom elements")
    class CustomElements {

        @Test
        @DisplayName("ItemElement.wrap validates element/value/STRING/field and forwards delegate methods")
        void itemElementWrapAndDelegation() throws Exception {
            ResourcefulConfigElement nonEntry = predicate -> false;
            assertNull(ItemElement.wrap(nonEntry));

            ResourcefulConfigEntry nonValue = Mockito.mock(ResourcefulConfigEntry.class);
            assertNull(ItemElement.wrap(entryElement("non_value", nonValue)));

            ResourcefulConfigValueEntry intEntry = valueEntry(EntryType.INTEGER, SampleFields.class.getDeclaredField("slotField"));
            assertNull(ItemElement.wrap(entryElement("int_entry", intEntry)));

            ResourcefulConfigValueEntry missingField = Mockito.mock(ResourcefulConfigValueEntry.class);
            Mockito.when(missingField.type()).thenReturn(EntryType.STRING);
            assertNull(ItemElement.wrap(entryElement("missing_field", missingField)));

            ResourcefulConfigValueEntry untagged = valueEntry(EntryType.STRING, SampleFields.class.getDeclaredField("plainString"));
            ItemElement untaggedItem = ItemElement.wrap(entryElement("plain_item", untagged));
            assertNotNull(untaggedItem);
            assertEquals("", untaggedItem.tag());

            Identifier rendererId = Identifier.fromNamespaceAndPath("bazaarutils", "item");
            ResourcefulConfigValueEntry tagged = valueEntry(EntryType.STRING, SampleFields.class.getDeclaredField("taggedItem"));
            ResourcefulConfigEntryElement delegate = Mockito.mock(ResourcefulConfigEntryElement.class);
            Mockito.when(delegate.entry()).thenReturn(tagged);
            Mockito.when(delegate.id()).thenReturn("tagged_item");
            Mockito.when(delegate.renderer()).thenReturn(rendererId);
            Mockito.when(delegate.isHidden()).thenReturn(true);
            Mockito.when(delegate.search(Mockito.any())).thenReturn(true);

            ItemElement wrapped = ItemElement.wrap(delegate);
            assertNotNull(wrapped);
            assertEquals("skyblock:bazaar", wrapped.tag());
            assertSame(tagged, wrapped.valueEntry());
            assertSame(tagged, wrapped.entry());
            assertEquals("tagged_item", wrapped.id());
            assertEquals(rendererId, wrapped.renderer());
            assertTrue(wrapped.isHidden());
            assertTrue(wrapped.search(term -> true));
            assertEquals(Component.literal("Title"), wrapped.title());
            assertEquals(Component.literal("Comment"), wrapped.description());
        }

        @Test
        @DisplayName("SlotElement.wrap validates INTEGER and @ContainerSlot and exposes grid metadata")
        void slotElementWrapAndMetadata() throws Exception {
            ResourcefulConfigValueEntry strEntry = valueEntry(EntryType.STRING, SampleFields.class.getDeclaredField("plainString"));
            assertNull(SlotElement.wrap(entryElement("str", strEntry)));

            ResourcefulConfigValueEntry plainInt = valueEntry(EntryType.INTEGER, SampleFields.class.getDeclaredField("plainInt"));
            assertNull(SlotElement.wrap(entryElement("plain_int", plainInt)));

            ResourcefulConfigValueEntry slotValue = valueEntry(EntryType.INTEGER, SampleFields.class.getDeclaredField("slotField"));
            SlotElement wrapped = SlotElement.wrap(entryElement("slot_field", slotValue));
            assertNotNull(wrapped);
            assertEquals(6, wrapped.rows());
            assertEquals(9, wrapped.cols());
            assertEquals(54, wrapped.totalSlots());
            assertNotNull(wrapped.provider());
            MinecraftTestSupport.bootstrap();
            assertTrue(wrapped.provider().getStack(0, 0).isEmpty());
            assertSame(slotValue, wrapped.valueEntry());
            assertEquals("slot_field", wrapped.id());
        }

        @Test
        @DisplayName("SoundElement.wrap validates STRING and parses optional @SoundTag filter")
        void soundElementWrapAndFilter() throws Exception {
            ResourcefulConfigValueEntry intEntry = valueEntry(EntryType.INTEGER, SampleFields.class.getDeclaredField("slotField"));
            assertNull(SoundElement.wrap(entryElement("int", intEntry)));

            ResourcefulConfigValueEntry untagged = valueEntry(EntryType.STRING, SampleFields.class.getDeclaredField("plainString"));
            SoundElement allSounds = SoundElement.wrap(entryElement("all_sounds", untagged));
            assertNotNull(allSounds);
            assertEquals(new SoundsRepo.SoundFilter.All(), allSounds.filter());

            ResourcefulConfigValueEntry tagged = valueEntry(EntryType.STRING, SampleFields.class.getDeclaredField("taggedSound"));
            SoundElement filtered = SoundElement.wrap(entryElement("tagged_sound", tagged));
            assertNotNull(filtered);
            assertTrue(filtered.filter().matches(Identifier.fromNamespaceAndPath("minecraft", "ui.button.click")));
            assertTrue(filtered.filter().matches(Identifier.fromNamespaceAndPath("bazaarutils", "ping")));
            assertFalse(filtered.filter().matches(Identifier.fromNamespaceAndPath("minecraft", "entity.cow.ambient")));
            assertSame(tagged, filtered.valueEntry());
            assertEquals("tagged_sound", filtered.id());
        }
    }

    @Nested
    @DisplayName("TranslatableEnum")
    class TranslatableEnums {

        @ParameterizedTest(name = "locale={0}")
        @ValueSource(strings = {"", "tr-TR"})
        @DisplayName("uses Locale.ROOT for serialized names, translation keys, and tooltips")
        void formatsKeysAndTooltipsLocaleIndependently(String localeTag) {
            Locale previous = Locale.getDefault();
            try {
                Locale.setDefault(localeTag.isEmpty() ? Locale.ROOT : Locale.forLanguageTag(localeTag));

                assertEquals("item_info", HintEnum.ITEM_INFO.getSerializedName());
                assertEquals("bazaarutils.test.item_info.label", HintEnum.ITEM_INFO.getTranslationKey());
                assertEquals(Component.translatable("bazaarutils.test.item_info.hint"), HintEnum.ITEM_INFO.getTooltip());

                assertEquals("item_info", LabelTooltipEnum.ITEM_INFO.getSerializedName());
                assertEquals("bazaarutils.test.item_info.label", LabelTooltipEnum.ITEM_INFO.getTranslationKey());
                assertEquals(Component.translatable("bazaarutils.test.item_info.label"), LabelTooltipEnum.ITEM_INFO.getTooltip());
            } finally {
                Locale.setDefault(previous);
            }
        }
    }

    // ── Test helpers and fixtures ─────────────────────────────────────────

    private static ResourcefulConfigEntryElement entryElement(String id, ResourcefulConfigEntry entry) {
        return new ResourcefulConfigEntryElement() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public ResourcefulConfigEntry entry() {
                return entry;
            }

            @Override
            public boolean search(Predicate<String> predicate) {
                return false;
            }
        };
    }

    private static ResourcefulConfigValueEntry valueEntry(EntryType type, Field field) {
        ResourcefulConfigFieldBackedValueEntry entry = Mockito.mock(ResourcefulConfigFieldBackedValueEntry.class);
        EntryData data = new EntryData(TranslatableValue.literal("Title"), TranslatableValue.literal("Comment"), Map.of());
        Mockito.lenient().when(entry.type()).thenReturn(type);
        Mockito.lenient().when(entry.field()).thenReturn(field);
        Mockito.lenient().when(entry.options()).thenReturn(data);

        return entry;
    }

    public static final class AlwaysTrue implements ConfigCondition {
        public AlwaysTrue() {}

        @Override
        public boolean shouldShow(@NotNull Optional<?> instance) {
            return true;
        }
    }

    public static final class AlwaysFalse implements ConfigCondition {
        public AlwaysFalse() {}

        @Override
        public boolean shouldShow(@NotNull Optional<?> instance) {
            return false;
        }
    }

    public static final class NoDefaultCtor implements ConfigCondition {
        public NoDefaultCtor(String ignored) {}

        @Override
        public boolean shouldShow(@NotNull Optional<?> instance) {
            return false;
        }
    }

    public static final class ThrowingCtor implements ConfigCondition {
        public ThrowingCtor() {
            throw new IllegalStateException("boom");
        }

        @Override
        public boolean shouldShow(@NotNull Optional<?> instance) {
            return false;
        }
    }

    public static final class AllOfTrue extends AllOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[] { AlwaysTrue.class, AlwaysTrue.class };
        }
    }

    public static final class AllOfMixed extends AllOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[] { AlwaysTrue.class, AlwaysFalse.class };
        }
    }

    public static final class AllOfEmpty extends AllOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[0];
        }
    }

    public static final class AnyOfMixed extends AnyOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[] { AlwaysFalse.class, AlwaysTrue.class };
        }
    }

    public static final class AnyOfFalse extends AnyOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[] { AlwaysFalse.class, AlwaysFalse.class };
        }
    }

    public static final class AnyOfEmpty extends AnyOf {
        @Override
        @SuppressWarnings("unchecked")
        protected Class<? extends ConfigCondition>[] conditions() {
            return (Class<? extends ConfigCondition>[]) new Class<?>[0];
        }
    }

    public static final class NotTrue extends Not {
        @Override
        protected Class<? extends ConfigCondition> condition() {
            return AlwaysTrue.class;
        }
    }

    public static final class NotFalse extends Not {
        @Override
        protected Class<? extends ConfigCondition> condition() {
            return AlwaysFalse.class;
        }
    }

    private static class BaseOwner {
        @SuppressWarnings("unused")
        private final String baseTag;

        private BaseOwner(String baseTag) {
            this.baseTag = baseTag;
        }
    }

    private static final class SubOwner extends BaseOwner {
        private final String mode;

        private SubOwner(String mode, String baseTag) {
            super(baseTag);
            this.mode = mode;
        }

        private String mode() {
            return mode;
        }
    }

    @SuppressWarnings("unused")
    private static final class SampleFields {
        String plainString = "";

        @ItemTag("skyblock:bazaar")
        String taggedItem = "";

        int plainInt = 0;

        @ContainerSlot(rows = 6, cols = 9, provider = "missing_provider")
        int slotField = 0;

        @SoundTag({"ui", "bazaarutils:"})
        String taggedSound = "";
    }

    private enum HintEnum implements TranslatableEnum.WithHint {
        ITEM_INFO;

        @Override
        public @NotNull String translationPrefix() {
            return "bazaarutils.test";
        }
    }

    private enum LabelTooltipEnum implements TranslatableEnum.WithLabelTooltip {
        ITEM_INFO;

        @Override
        public @NotNull String translationPrefix() {
            return "bazaarutils.test";
        }
    }
}
