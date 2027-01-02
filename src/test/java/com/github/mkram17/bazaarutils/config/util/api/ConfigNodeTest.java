package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;
import com.github.mkram17.bazaarutils.config.util.api.annotations.PreserveOnReset;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulconfig.api.annotations.Category;
import com.teamresourceful.resourcefulconfig.api.annotations.Config;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.loader.Configurator;
import com.teamresourceful.resourcefulconfig.api.patching.ConfigPatchEvent;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigCategory;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.Observable;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigListEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigObjectEntry;
import com.teamresourceful.resourcefulconfig.api.types.info.ResourcefulConfigInfo;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryData;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObservableEntry;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("unit")
@DisplayName("ConfigNode and ConfigRegistrar")
class ConfigNodeTest {

    @Nested
    @DisplayName("ConfigPath")
    class PathOperations {

        @Test
        @DisplayName("parses, formats, appends children, and navigates parents")
        void pathBasics() {
            assertTrue(ConfigPath.ROOT.isRoot());
            assertNull(ConfigPath.ROOT.leaf());
            assertEquals(Optional.empty(), ConfigPath.ROOT.parent());
            assertEquals("", ConfigPath.ROOT.format());
            assertEquals(ConfigPath.ROOT, ConfigPath.parse(""));
            assertEquals(ConfigPath.ROOT, ConfigPath.of());

            ConfigPath path = ConfigPath.parse("buttons.bookmarks.open_bookmark");
            assertFalse(path.isRoot());
            assertEquals("open_bookmark", path.leaf());
            assertEquals("buttons.bookmarks.open_bookmark", path.format());
            assertEquals(ConfigPath.of("buttons", "bookmarks", "open_bookmark"), path);
            assertEquals(Optional.of(ConfigPath.of("buttons", "bookmarks")), path.parent());
            assertEquals(path, ConfigPath.of("buttons", "bookmarks").child("open_bookmark"));
            assertEquals(Optional.of(ConfigPath.ROOT), ConfigPath.of("buttons").parent());
        }
    }

    @Nested
    @DisplayName("ConfigRegistrar")
    class Registration {

        @Test
        @DisplayName("registers patch callbacks and invokes them with version, input JSON, and returned result")
        void registersAndAppliesPatchCallbacks() {
            Configurator configurator = Mockito.mock(Configurator.class);
            FakeConfig registeredConfig = new FakeConfig("test/versioned", List.of(), new LinkedHashMap<>());
            Mockito.when(configurator.getConfig(VersionedRoot.class)).thenReturn(registeredConfig);

            Map<Integer, UnaryOperator<JsonObject>> patches = new LinkedHashMap<>();
            patches.put(1, json -> {
                json.addProperty("step1", true);
                return json;
            });
            patches.put(2, json -> {
                JsonObject replacement = json.deepCopy();
                replacement.addProperty("step2", "applied");

                return replacement;
            });

            ResourcefulConfig actual = ConfigRegistrar.register(VersionedRoot.class, configurator, patches);
            assertSame(registeredConfig, actual);

            @SuppressWarnings("unchecked")
            ArgumentCaptor<Consumer<ConfigPatchEvent>> captor = ArgumentCaptor.forClass(Consumer.class);
            Mockito.verify(configurator).register(Mockito.eq(VersionedRoot.class), captor.capture());

            Map<Integer, UnaryOperator<JsonObject>> recordedCallbacks = new LinkedHashMap<>();
            ConfigPatchEvent fakeEvent = recordedCallbacks::put;
            captor.getValue().accept(fakeEvent);

            assertEquals(List.of(1, 2), new ArrayList<>(recordedCallbacks.keySet()));

            JsonObject input1 = new JsonObject();
            JsonObject out1 = recordedCallbacks.get(1).apply(input1);
            assertSame(input1, out1);
            assertTrue(out1.get("step1").getAsBoolean());

            JsonObject input2 = new JsonObject();
            input2.addProperty("origin", 7);
            JsonObject out2 = recordedCallbacks.get(2).apply(input2);
            assertEquals(7, out2.get("origin").getAsInt());
            assertEquals("applied", out2.get("step2").getAsString());
        }

        @Test
        @DisplayName("rejects missing @Config and patch count mismatch before calling Configurator")
        void rejectsMissingConfigAndPatchCountMismatch() {
            Configurator configurator = Mockito.mock(Configurator.class);

            assertThrows(IllegalStateException.class,
                    () -> ConfigRegistrar.register(MissingConfigAnnotation.class, configurator, Map.of()));

            IllegalStateException ex = assertThrows(
                    IllegalStateException.class,
                    () -> ConfigRegistrar.register(VersionedRoot.class, configurator, Map.of(1, UnaryOperator.identity()))
            );
            assertTrue(ex.getMessage().contains("VersionedRoot"));
            assertTrue(ex.getMessage().contains("version (3)"));
            Mockito.verifyNoInteractions(configurator);
        }

        @Test
        @DisplayName("ConfigElementFieldStore.withOwner and putScoped propagate active owner metadata")
        void fieldStoreWithOwnerAndPutScopedWork() throws Exception {
            Field field = MixedObject.class.getDeclaredField("innerNormal");
            MixedObject owner = new MixedObject();
            RecordingEntry scoped = new RecordingEntry();
            RecordingEntry unbound = new RecordingEntry();

            ConfigElementFieldStore.withOwner(owner, () -> ConfigElementFieldStore.putScoped(scoped, field));
            ConfigElementFieldStore.putScoped(unbound, field);

            var scopedCtx = ConfigElementFieldStore.get(scoped).orElseThrow();
            assertSame(field, scopedCtx.field());
            assertEquals(Optional.of(owner), scopedCtx.owner());
            assertEquals(Optional.empty(), ConfigElementFieldStore.get(unbound).orElseThrow().owner());
        }

        @Test
        @DisplayName("wires Observable listeners via ConfigRegistrar.register when config contains ParsedObservableEntry")
        void wiresObservableListenersDuringRegister() {
            Configurator configurator = Mockito.mock(Configurator.class);
            ParsedObservableEntry observableEntry = Mockito.mock(ParsedObservableEntry.class);
            @SuppressWarnings("unchecked")
            Observable<Object> observable = Mockito.mock(Observable.class);
            Mockito.when(observableEntry.observable()).thenReturn((Observable) observable);

            FakeConfig registeredConfig = new FakeConfig(
                    "test/obs",
                    List.of(new FakeEntryElement("flag", observableEntry)),
                    new LinkedHashMap<>());
            Mockito.when(configurator.getConfig(ObsRoot.class)).thenReturn(registeredConfig);

            ConfigRegistrar.register(ObsRoot.class, configurator, Map.of());
            Mockito.verify(observable).addListener(Mockito.any());
        }
    }

    @Nested
    @DisplayName("RootAndCategoryProjection")
    class RootAndCategoryProjection {

        @Test
        @DisplayName("distinguishes Root from Category and reconstructs Category path via parent()")
        void distinguishesRootFromCategory() {
            FakeConfig rootConfig = bindClass(
                    new FakeConfig("test/root", List.of(), new LinkedHashMap<>()),
                    ResetFixtureRoot.class
            );
            FakeCategory parentCategory = bindClass(
                    new FakeCategory("buttons", rootConfig, List.of(), new LinkedHashMap<>()),
                    CategoryA.class
            );
            FakeCategory nestedCategory = bindClass(
                    new FakeCategory("bookmarks", parentCategory, List.of(), new LinkedHashMap<>()),
                    CategoryB.class
            );

            ConfigNode.Root rootNode = ConfigNode.root(rootConfig);
            assertEquals(ConfigPath.ROOT, rootNode.path());
            assertEquals("test/root", rootNode.id());
            assertSame(ResetFixtureRoot.class, rootNode.backingClass());
            assertInstanceOf(ConfigNode.Root.class, ConfigNode.of(rootConfig));

            ConfigNode.Category nestedNode = assertInstanceOf(ConfigNode.Category.class, ConfigNode.of(nestedCategory));
            assertEquals("bookmarks", nestedNode.id());
            assertEquals(ConfigPath.of("buttons", "bookmarks"), nestedNode.path());
            assertSame(CategoryB.class, nestedNode.backingClass());

            assertThrows(IllegalArgumentException.class, () -> ConfigNode.root(nestedCategory));
        }

        @Test
        @DisplayName("resolves distinct categories with the same local ID by hierarchical ConfigPath without collision")
        void resolvesDistinctParentsByHierarchicalPath() {
            RecordingEntry entryA = new RecordingEntry();
            RecordingEntry entryB = new RecordingEntry();

            FakeConfig subA = bindClass(
                    new FakeConfig("dup", List.of(new FakeEntryElement("flag", entryA)), new LinkedHashMap<>()),
                    CategoryA.class
            );
            FakeConfig subB = bindClass(
                    new FakeConfig("dup", List.of(new FakeEntryElement("flag", entryB)), new LinkedHashMap<>()),
                    CategoryB.class
            );
            FakeConfig parentA = new FakeConfig("parent_a", List.of(), new LinkedHashMap<>(Map.of("dup", subA)));
            FakeConfig parentB = new FakeConfig("parent_b", List.of(), new LinkedHashMap<>(Map.of("dup", subB)));
            FakeConfig root = new FakeConfig("test/distinct_parents", List.of(),
                    new LinkedHashMap<>(Map.of("parent_a", parentA, "parent_b", parentB)));

            ConfigNode.Root tree = ConfigNode.root(root);

            ConfigNode.Category catA = assertInstanceOf(ConfigNode.Category.class,
                    tree.find("parent_a", "dup").orElseThrow());
            ConfigNode.Category catB = assertInstanceOf(ConfigNode.Category.class,
                    tree.find("parent_b", "dup").orElseThrow());

            assertSame(CategoryA.class, catA.backingClass());
            assertSame(CategoryB.class, catB.backingClass());
            assertTrue(tree.find("parent_a", "dup", "flag").isPresent());
            assertTrue(tree.find("parent_b", "dup", "flag").isPresent());
            assertEquals(Optional.empty(), tree.find("parent_a", "missing"));
        }

        @Test
        @DisplayName("walk(Predicate) prunes subtrees lazily without descending into preserved categories")
        void walkPredicatePrunesSubtrees() {
            RecordingEntry visible = new RecordingEntry();
            RecordingEntry pruned = new RecordingEntry();

            FakeConfig preservedCat = bindClass(
                    new FakeConfig("preserved_cat", List.of(new FakeEntryElement("kept", pruned)), new LinkedHashMap<>()),
                    PreservedCategory.class
            );
            FakeConfig root = new FakeConfig(
                    "test/reset_fixture",
                    List.of(new FakeEntryElement("normal_field", visible)),
                    new LinkedHashMap<>(Map.of("preserved_cat", preservedCat))
            );

            List<ConfigPath> visited = ConfigNode.root(root)
                    .walk(node -> !PreserveOnReset.PREDICATE.test(node))
                    .map(ConfigNode::path)
                    .toList();

            assertTrue(visited.contains(ConfigPath.ROOT));
            assertTrue(visited.contains(ConfigPath.of("normal_field")));
            assertTrue(visited.contains(ConfigPath.of("preserved_cat")));
            assertFalse(visited.contains(ConfigPath.of("preserved_cat", "kept")));
        }
    }

    @Nested
    @DisplayName("ResetPreservation")
    class ResetPreservation {

        @Test
        @DisplayName("root @PreserveOnReset skips the entire config tree")
        void rootPreserveOnResetSkipsEntireTree() {
            RecordingEntry entry = new RecordingEntry();
            RecordingEntry categoryEntry = new RecordingEntry();
            FakeConfig category = new FakeConfig(
                    "plain_cat",
                    List.of(new FakeEntryElement("cat_field", categoryEntry)),
                    new LinkedHashMap<>()
            );
            FakeConfig root = bindClass(
                    new FakeConfig(
                            "test/preserved_root",
                            List.of(new FakeEntryElement("root_field", entry)),
                            new LinkedHashMap<>(Map.of("plain_cat", category))
                    ),
                    PreservedRoot.class
            );

            ConfigNode.root(root).reset(PreserveOnReset.PREDICATE);

            assertEquals(0, entry.resetCount);
            assertEquals(0, categoryEntry.resetCount);
        }

        @Test
        @DisplayName("honors @PreserveOnReset across categories, fields, @ConfigObjects, superclasses, lists, and ignores non-entry elements")
        void honorsPreserveOnResetAcrossTree() throws Exception {
            RecordingEntry normalField = bindField(new RecordingEntry(), ResetFixtureRoot.class, "NORMAL_FIELD");
            RecordingEntry preservedField = bindField(new RecordingEntry(), ResetFixtureRoot.class, "PRESERVED_FIELD");
            RecordingEntry superclassPreservedField = bindField(new RecordingEntry(), ResetFixtureBase.class, "SUPER_PRESERVED");

            RecordingObjectEntry preservedObjectField = bindField(
                    new RecordingObjectEntry(new NormalObject(), List.of()),
                    ResetFixtureRoot.class,
                    "PRESERVED_OBJECT_FIELD"
            );
            RecordingObjectEntry preservedObjectType = bindField(
                    new RecordingObjectEntry(new PreservedObject(), List.of()),
                    ResetFixtureRoot.class,
                    "PRESERVED_OBJECT_TYPE"
            );

            RecordingEntry innerNormal = bindField(new RecordingEntry(), MixedObject.class, "innerNormal");
            RecordingEntry innerPreserved = bindField(new RecordingEntry(), MixedObject.class, "innerPreserved");
            RecordingObjectEntry mixedObject = bindField(
                    new RecordingObjectEntry(
                            new MixedObject(),
                            List.of(
                                    new FakeEntryElement("inner_normal", innerNormal),
                                    new FakeEntryElement("inner_preserved", innerPreserved)
                            )
                    ),
                    ResetFixtureRoot.class,
                    "MIXED_OBJECT"
            );

            RecordingListEntry normalList = bindField(new RecordingListEntry(String.class), ResetFixtureRoot.class, "NORMAL_LIST");
            RecordingListEntry preservedListField = bindField(new RecordingListEntry(String.class), ResetFixtureRoot.class, "PRESERVED_LIST_FIELD");
            RecordingListEntry preservedListElementType = bindField(
                    new RecordingListEntry(PreservedObject.class),
                    ResetFixtureRoot.class,
                    "PRESERVED_LIST_ELEMENT_TYPE"
            );

            RecordingEntry preservedCategoryEntry = bindField(new RecordingEntry(), PreservedCategory.class, "KEPT");
            FakeConfig preservedCategory = bindClass(
                    new FakeConfig(
                            "preserved_cat",
                            List.of(new FakeEntryElement("kept", preservedCategoryEntry)),
                            new LinkedHashMap<>()
                    ),
                    PreservedCategory.class
            );

            ResourcefulConfigElement nonEntryElement = predicate -> false;

            FakeConfig rootConfig = bindClass(
                    new FakeConfig(
                            "test/reset_fixture",
                            List.of(
                                    nonEntryElement,
                                    new FakeEntryElement("normal_field", normalField),
                                    new FakeEntryElement("preserved_field", preservedField),
                                    new FakeEntryElement("super_preserved", superclassPreservedField),
                                    new FakeEntryElement("preserved_object_field", preservedObjectField),
                                    new FakeEntryElement("preserved_object_type", preservedObjectType),
                                    new FakeEntryElement("mixed_object", mixedObject),
                                    new FakeEntryElement("normal_list", normalList),
                                    new FakeEntryElement("preserved_list_field", preservedListField),
                                    new FakeEntryElement("preserved_list_element_type", preservedListElementType)
                            ),
                            new LinkedHashMap<>(Map.of("preserved_cat", preservedCategory))
                    ),
                    ResetFixtureRoot.class
            );

            ConfigNode.root(rootConfig).reset(PreserveOnReset.PREDICATE);

            assertEquals(1, normalField.resetCount);
            assertEquals(1, innerNormal.resetCount);
            assertEquals(1, normalList.resetCount);

            assertEquals(0, preservedField.resetCount);
            assertEquals(0, superclassPreservedField.resetCount);
            assertEquals(0, preservedObjectField.resetCount);
            assertEquals(0, preservedObjectType.resetCount);
            assertEquals(0, innerPreserved.resetCount);
            assertEquals(0, preservedListField.resetCount);
            assertEquals(0, preservedListElementType.resetCount);
            assertEquals(0, preservedCategoryEntry.resetCount);
        }

        @Test
        @DisplayName("null objectEntry.instance() falls back to field type, or resets objectEntry directly when unexpanded")
        void nullObjectInstanceFallsBackToFieldTypeOrDirectReset() throws Exception {
            RecordingEntry childNormal = bindField(new RecordingEntry(), MixedObject.class, "innerNormal");
            RecordingEntry childPreserved = bindField(new RecordingEntry(), MixedObject.class, "innerPreserved");
            RecordingObjectEntry nullWithChildren = bindField(
                    new RecordingObjectEntry(
                            null,
                            List.of(
                                    new FakeEntryElement("inner_normal", childNormal),
                                    new FakeEntryElement("inner_preserved", childPreserved)
                            )
                    ),
                    ResetFixtureRoot.class,
                    "MIXED_OBJECT"
            );
            RecordingObjectEntry nullPreservedType = bindField(
                    new RecordingObjectEntry(null, List.of()),
                    ResetFixtureRoot.class,
                    "PRESERVED_OBJECT_TYPE"
            );
            RecordingObjectEntry nullWithoutChildren = new RecordingObjectEntry(null, List.of());

            FakeConfig rootConfig = new FakeConfig(
                    "test/null_objects",
                    List.of(
                            new FakeEntryElement("mixed_object", nullWithChildren),
                            new FakeEntryElement("preserved_object_type", nullPreservedType),
                            new FakeEntryElement("unmapped_object", nullWithoutChildren)
                    ),
                    new LinkedHashMap<>()
            );

            ConfigNode.root(rootConfig).reset(PreserveOnReset.PREDICATE);

            assertEquals(0, nullWithChildren.resetCount);
            assertEquals(1, childNormal.resetCount);
            assertEquals(0, childPreserved.resetCount);
            assertEquals(0, nullPreservedType.resetCount);
            assertEquals(1, nullWithoutChildren.resetCount);
        }

        @Test
        @DisplayName("supports subtree reset and custom preserve predicates")
        void supportsSubtreeResetAndCustomPreservePredicate() throws Exception {
            RecordingEntry rootEntry = bindField(new RecordingEntry(), ResetFixtureRoot.class, "NORMAL_FIELD");
            RecordingEntry innerNormal = bindField(new RecordingEntry(), MixedObject.class, "innerNormal");
            RecordingEntry innerPreserved = bindField(new RecordingEntry(), MixedObject.class, "innerPreserved");
            RecordingObjectEntry mixedObject = bindField(
                    new RecordingObjectEntry(
                            new MixedObject(),
                            List.of(
                                    new FakeEntryElement("inner_normal", innerNormal),
                                    new FakeEntryElement("inner_preserved", innerPreserved)
                            )
                    ),
                    ResetFixtureRoot.class,
                    "MIXED_OBJECT"
            );

            FakeConfig rootConfig = new FakeConfig(
                    "test/reset_fixture",
                    List.of(
                            new FakeEntryElement("normal_field", rootEntry),
                            new FakeEntryElement("mixed_object", mixedObject)
                    ),
                    new LinkedHashMap<>()
            );

            ConfigNode.Root tree = ConfigNode.root(rootConfig);
            tree.find("mixed_object").orElseThrow().reset(PreserveOnReset.PREDICATE);

            assertEquals(0, rootEntry.resetCount);
            assertEquals(1, innerNormal.resetCount);
            assertEquals(0, innerPreserved.resetCount);

            tree.reset(PreserveOnReset.PREDICATE.or(node -> node.path().equals(ConfigPath.of("normal_field"))));
            assertEquals(0, rootEntry.resetCount);
            assertEquals(2, innerNormal.resetCount);
        }
    }

    @Nested
    @DisplayName("CategoryLookup")
    class CategoryLookup {

        @Test
        @DisplayName("findCategory resolves nested categories by backing class")
        void findsCategoryByBackingClass() {
            FakeConfig nestedCategory = bindClass(
                    new FakeConfig("nested", List.of(), new LinkedHashMap<>()),
                    CategoryB.class
            );
            FakeConfig rootConfig = new FakeConfig(
                    "test/refs",
                    List.of(),
                    new LinkedHashMap<>(Map.of("nested", nestedCategory))
            );

            ConfigNode.Root tree = ConfigNode.root(rootConfig);

            assertSame(nestedCategory, tree.findCategory(CategoryB.class).orElseThrow().config());
            assertEquals(Optional.empty(), tree.findCategory(CategoryA.class));
        }
    }

    private static <T extends ResourcefulConfig> T bindClass(T config, Class<?> backingClass) {
        ConfigElementFieldStore.put(config, backingClass, Optional.empty());
        return config;
    }

    private static <T extends ResourcefulConfigEntry> T bindField(T entry, Class<?> ownerClass, String fieldName)
            throws NoSuchFieldException {
        Field field = ownerClass.getDeclaredField(fieldName);
        ConfigElementFieldStore.put(entry, field, Optional.empty());

        return entry;
    }

    // ── Lightweight Recording Fakes (0 Mockito mocks) ─────────────────────

    private static class FakeConfig implements ResourcefulConfig {
        private final String id;
        private final List<ResourcefulConfigElement> elements;
        private final LinkedHashMap<String, ResourcefulConfig> categories;

        private FakeConfig(
                String id,
                List<ResourcefulConfigElement> elements,
                LinkedHashMap<String, ResourcefulConfig> categories
        ) {
            this.id = id;
            this.elements = elements;
            this.categories = categories;
        }

        @Override
        public List<ResourcefulConfigElement> elements() {
            return elements;
        }

        @Override
        public LinkedHashMap<String, ResourcefulConfig> categories() {
            return categories;
        }

        @Override
        public ResourcefulConfigInfo info() {
            return null;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public void save() {}

        @Override
        public void load(Consumer<ConfigPatchEvent> handler) {}
    }

    private static final class FakeCategory extends FakeConfig implements ResourcefulConfigCategory {
        private final ResourcefulConfig parent;

        private FakeCategory(
                String id,
                ResourcefulConfig parent,
                List<ResourcefulConfigElement> elements,
                LinkedHashMap<String, ResourcefulConfig> categories
        ) {
            super(id, elements, categories);
            this.parent = parent;
        }

        @Override
        public ResourcefulConfig parent() {
            return parent;
        }
    }

    private record FakeEntryElement(String id, ResourcefulConfigEntry entry) implements ResourcefulConfigEntryElement {
        @Override
        public boolean search(Predicate<String> predicate) {
            return false;
        }
    }

    private static class RecordingEntry implements ResourcefulConfigEntry {
        int resetCount;

        @Override
        public EntryType type() {
            return EntryType.BOOLEAN;
        }

        @Override
        public EntryData options() {
            return null;
        }

        @Override
        public void reset() {
            resetCount++;
        }
    }

    private static final class RecordingObjectEntry extends RecordingEntry implements ResourcefulConfigObjectEntry {
        private final Object instance;
        private final List<ResourcefulConfigElement> children;

        private RecordingObjectEntry(Object instance, List<ResourcefulConfigElement> children) {
            this.instance = instance;
            this.children = children;
        }

        @Override
        public EntryType type() {
            return EntryType.OBJECT;
        }

        @Override
        public Object instance() {
            return instance;
        }

        @Override
        public List<ResourcefulConfigElement> elements() {
            return children;
        }
    }

    private static final class RecordingListEntry extends RecordingEntry implements ResourcefulConfigListEntry {
        private final Class<?> objectType;
        private final List<ResourcefulConfigEntry> entries;

        private RecordingListEntry(Class<?> objectType, List<ResourcefulConfigEntry> entries) {
            this.objectType = objectType;
            this.entries = entries;
        }

        private RecordingListEntry(Class<?> objectType) {
            this(objectType, List.of());
        }

        @Override
        public EntryType type() {
            return EntryType.LIST;
        }

        @Override
        public Class<?> objectType() {
            return objectType;
        }

        @Override
        public int size() {
            return entries.size();
        }

        @Override
        public ResourcefulConfigEntry get(int index) {
            return entries.get(index);
        }

        @Override
        public void move(int from, int to) {}

        @Override
        public void remove(int index) {}

        @Override
        public void clear() {}

        @Override
        public void add(int index) {}

        @Override
        public Component getTitle(int index) {
            return Component.empty();
        }

        @Override
        public Component getDescription(int index) {
            return Component.empty();
        }
    }

    // ── Contract test fixtures ────────────────────────────────────────────

    @Config(value = "test/versioned", version = 3)
    public static final class VersionedRoot {}

    @Config(value = "test/obs", version = 1)
    public static final class ObsRoot {}

    public static final class MissingConfigAnnotation {}

    @Category("dup")
    public static final class CategoryA {}

    @Category("dup")
    public static final class CategoryB {}

    @Config(value = "test/preserved_root", version = 1)
    @PreserveOnReset
    public static final class PreservedRoot {
        @ConfigEntry(id = "root_field")
        public static boolean ROOT_FIELD = true;
    }

    @ConfigObject
    public static final class NormalObject {}

    @ConfigObject
    @PreserveOnReset
    public static final class PreservedObject {}

    @ConfigObject
    public static final class MixedObject {
        @ConfigEntry(id = "inner_normal")
        public boolean innerNormal = true;

        @ConfigEntry(id = "inner_preserved")
        @PreserveOnReset
        public boolean innerPreserved = true;
    }

    @Category("preserved_cat")
    @PreserveOnReset
    public static final class PreservedCategory {
        @ConfigEntry(id = "kept")
        public static boolean KEPT = true;
    }

    public static class ResetFixtureBase {
        @ConfigEntry(id = "super_preserved")
        @PreserveOnReset
        public static boolean SUPER_PRESERVED = true;
    }

    @Config(value = "test/reset_fixture", categories = { PreservedCategory.class }, version = 1)
    public static final class ResetFixtureRoot extends ResetFixtureBase {
        @ConfigEntry(id = "normal_field")
        public static boolean NORMAL_FIELD = true;

        @ConfigEntry(id = "preserved_field")
        @PreserveOnReset
        public static boolean PRESERVED_FIELD = true;

        @ConfigEntry(id = "preserved_object_field")
        @PreserveOnReset
        public static final NormalObject PRESERVED_OBJECT_FIELD = new NormalObject();

        @ConfigEntry(id = "preserved_object_type")
        public static final PreservedObject PRESERVED_OBJECT_TYPE = new PreservedObject();

        @ConfigEntry(id = "mixed_object")
        public static final MixedObject MIXED_OBJECT = new MixedObject();

        @ConfigEntry(id = "normal_list")
        public static final List<String> NORMAL_LIST = List.of();

        @ConfigEntry(id = "preserved_list_field")
        @PreserveOnReset
        public static final List<String> PRESERVED_LIST_FIELD = List.of();

        @ConfigEntry(id = "preserved_list_element_type")
        public static final List<PreservedObject> PRESERVED_LIST_ELEMENT_TYPE = List.of();
    }
}
