package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.config.util.ConfigElementFieldStore;

import com.google.common.collect.ImmutableList;
import com.google.common.graph.Traverser;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfig;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigButton;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigCategory;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigSeparatorElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.Observable;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigListEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigObjectEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigValueEntry;
import com.teamresourceful.resourcefulconfig.api.types.options.EntryType;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedListEntry;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObjectEntry;
import com.teamresourceful.resourcefulconfig.common.loader.entries.ParsedObservableEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Lazy, sealed algebraic view over ResourcefulConfig's runtime tree paired with its declaring
 * {@link AnnotatedElement} ({@link Class} or {@link Field}) and {@code @ConfigObject} owner.
 */
@NullMarked
public sealed interface ConfigNode
        permits ConfigNode.Container, ConfigNode.EntryNode, ConfigNode.Separator, ConfigNode.Button, ConfigNode.Custom {

    ConfigPath path();

    @Nullable AnnotatedElement source();

    Optional<Object> owner();

    ImmutableList<ConfigNode> children();

    default <A extends Annotation> @Nullable A annotation(Class<A> type) {
        AnnotatedElement src = source();

        return src != null ? src.getAnnotation(type) : null;
    }

    default boolean isAnnotated(Class<? extends Annotation> type) {
        AnnotatedElement src = source();

        return src != null && src.isAnnotationPresent(type);
    }

    /** Lazily streams this node and all descendants in depth-first pre-order. */
    default Stream<ConfigNode> walk() {
        Iterable<ConfigNode> traversal = Traverser.forTree(ConfigNode::children)
                .depthFirstPreOrder(this);

        return StreamSupport.stream(traversal.spliterator(), false);
    }

    /**
     * Lazily streams this node and descendants in depth-first pre-order, descending into a node's
     * children only when {@code descendInto} returns {@code true}.
     */
    default Stream<ConfigNode> walk(Predicate<ConfigNode> descendInto) {
        Iterable<ConfigNode> traversal = Traverser.<ConfigNode>forTree(
                node -> descendInto.test(node) ? node.children() : ImmutableList.of()
        ).depthFirstPreOrder(this);

        return StreamSupport.stream(traversal.spliterator(), false);
    }

    /** Resolves a relative {@link ConfigPath} by descending segment-by-segment without walking siblings. */
    default Optional<ConfigNode> find(ConfigPath relativePath) {
        ConfigNode current = this;

        for (String segment : relativePath.segments()) {
            ConfigNode next = null;
            for (ConfigNode child : current.children()) {
                String childId = switch (child) {
                    case Category cat -> cat.id();
                    case EntryNode entry -> entry.id();
                    case Root _, Separator _, Button _, Custom _ -> null;
                };

                if (segment.equals(childId)) {
                    next = child;
                    break;
                }
            }

            if (next == null) return Optional.empty();

            current = next;
        }

        return Optional.of(current);
    }

    default Optional<ConfigNode> find(String... segments) {
        return find(ConfigPath.of(segments));
    }

    default Optional<Category> findCategory(Class<?> categoryClass) {
        return walk()
                .filter(Category.class::isInstance)
                .map(Category.class::cast)
                .filter(category -> category.backingClass() == categoryClass)
                .findFirst();
    }

    /** Resets every entry under this node whose path does not pass through a node matching {@code preserve}. */
    default void reset(Predicate<ConfigNode> preserve) {
        walk(node -> !preserve.test(node))
                .filter(node -> !preserve.test(node))
                .forEach(node -> {
                    switch (node) {
                        case Container _, Separator _, Button _, Custom _ -> {}
                        case ObjectNode obj -> {
                            if (obj.entry().elements().isEmpty()) {
                                obj.entry().reset();
                            }
                        }
                        case EntryNode entry -> entry.entry().reset();
                    }
                });
    }

    /** Projects a root {@link ResourcefulConfig} into a {@link Root} node. */
    static Root root(ResourcefulConfig config) {
        if (config instanceof ResourcefulConfigCategory category) {
            throw new IllegalArgumentException(
                    "Expected a root ResourcefulConfig, got category '" + category.id() + "'"
            );
        }

        return new Root(config, backingClassOf(config));
    }

    /**
     * Projects a {@link ResourcefulConfig} into either a {@link Root} or a {@link Category}
     * (reconstructing the category's {@link ConfigPath} via {@link ResourcefulConfigCategory#parent()}).
     */
    static Container of(ResourcefulConfig config) {
        if (config instanceof ResourcefulConfigCategory category) {
            return new Category(pathOf(category), category.id(), category, backingClassOf(category));
        }

        return new Root(config, backingClassOf(config));
    }

    private static @Nullable Class<?> backingClassOf(ResourcefulConfig config) {
        return ConfigElementFieldStore.get(config)
                .map(ConfigElementFieldStore.Context::backingClass)
                .orElse(null);
    }

    private static ConfigPath pathOf(ResourcefulConfigCategory category) {
        Deque<String> segments = new ArrayDeque<>();
        ResourcefulConfig current = category;
        while (current instanceof ResourcefulConfigCategory cat) {
            segments.addFirst(cat.id());
            current = cat.parent();
        }

        return new ConfigPath(ImmutableList.copyOf(segments));
    }

    private static ConfigNode element(ConfigPath parentPath, ResourcefulConfigElement element) {
        return switch (element) {
            case ResourcefulConfigSeparatorElement separator -> {
                Optional<ConfigElementFieldStore.Context> ctx = ConfigElementFieldStore.get(separator);

                yield new Separator(
                        parentPath,
                        separator,
                        ctx.map(ConfigElementFieldStore.Context::field).orElse(null),
                        ctx.flatMap(ConfigElementFieldStore.Context::owner)
                );
            }
            case ResourcefulConfigButton button -> {
                Optional<ConfigElementFieldStore.Context> ctx = ConfigElementFieldStore.get(button);

                yield new Button(
                        parentPath,
                        button,
                        ctx.map(ConfigElementFieldStore.Context::field).orElse(null),
                        ctx.flatMap(ConfigElementFieldStore.Context::owner)
                );
            }
            case ResourcefulConfigEntryElement entryElement -> entryElement(parentPath, entryElement);
            default -> new Custom(parentPath, element);
        };
    }

    private static EntryNode entryElement(
            ConfigPath parentPath,
            ResourcefulConfigEntryElement entryElement
    ) {
        ConfigPath nodePath = parentPath.child(entryElement.id());
        ResourcefulConfigEntry entry = entryElement.entry();

        Field field;
        Optional<Object> owner;

        switch (entry) {
            case ResourcefulConfigFieldBackedValueEntry backed -> {
                field = backed.field();
                owner = Optional.ofNullable(backed.instance());
            }
            case ParsedObjectEntry object -> {
                field = object.field();
                owner = Optional.empty();
            }
            case ParsedListEntry list -> {
                field = list.field();
                owner = Optional.empty();
            }
            default -> {
                Optional<ConfigElementFieldStore.Context> stored = ConfigElementFieldStore.get(entry);
                field = stored.map(ConfigElementFieldStore.Context::field).orElse(null);
                owner = stored.flatMap(ConfigElementFieldStore.Context::owner);
            }
        }

        return switch (entry) {
            case ResourcefulConfigObjectEntry objectEntry -> new ObjectNode(nodePath, entryElement, objectEntry, field, owner);
            case ResourcefulConfigListEntry listEntry -> new ListNode(nodePath, entryElement, listEntry, field, owner);
            case ResourcefulConfigValueEntry valueEntry -> new Value(nodePath, entryElement, valueEntry, field, owner);
            default -> new CustomEntry(nodePath, entryElement, entry, field, owner);
        };
    }

    /** Common supertype for config containers ({@link Root} and {@link Category}). */
    sealed interface Container extends ConfigNode permits Root, Category {
        ResourcefulConfig config();

        @Nullable Class<?> backingClass();

        @Override
        default @Nullable AnnotatedElement source() {
            return backingClass();
        }

        @Override
        default Optional<Object> owner() {
            return Optional.empty();
        }

        @Override
        default ImmutableList<ConfigNode> children() {
            ImmutableList.Builder<ConfigNode> result = ImmutableList.builder();
            for (ResourcefulConfigElement child : config().elements()) {
                result.add(element(path(), child));
            }

            config().categories().forEach((id, subConfig) ->
                    result.add(new Category(path().child(id), id, subConfig, backingClassOf(subConfig)))
            );

            return result.build();
        }
    }

    /** Root {@code @Config} node at {@link ConfigPath#ROOT}. */
    record Root(
            ResourcefulConfig config,
            @Nullable Class<?> backingClass
    ) implements Container {
        @Override
        public ConfigPath path() {
            return ConfigPath.ROOT;
        }

        public String id() {
            return config.id();
        }

        public int version() {
            return config.version();
        }

        public void save() {
            config.save();
        }
    }

    /** Nested {@code @Category} node addressed by its key segment {@link #id()}. */
    record Category(
            ConfigPath path,
            String id,
            ResourcefulConfig config,
            @Nullable Class<?> backingClass
    ) implements Container {}

    sealed interface EntryNode extends ConfigNode permits Value, ObjectNode, ListNode, CustomEntry {
        ResourcefulConfigEntryElement element();

        ResourcefulConfigEntry entry();

        @Nullable Field field();

        @Override
        default @Nullable AnnotatedElement source() {
            return field();
        }

        default String id() {
            return element().id();
        }

        default EntryType entryType() {
            return entry().type();
        }
    }

    record Value(
            ConfigPath path,
            ResourcefulConfigEntryElement element,
            ResourcefulConfigValueEntry entry,
            @Nullable Field field,
            Optional<Object> owner
    ) implements EntryNode {
        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }

        public Optional<Observable<?>> observable() {
            return entry instanceof ParsedObservableEntry obs
                    ? Optional.of(obs.observable())
                    : Optional.empty();
        }
    }

    record ObjectNode(
            ConfigPath path,
            ResourcefulConfigEntryElement element,
            ResourcefulConfigObjectEntry entry,
            @Nullable Field field,
            Optional<Object> owner
    ) implements EntryNode {
        public @Nullable Class<?> objectType() {
            Object instance = entry.instance();
            if (instance != null) return instance.getClass();

            return field != null ? field.getType() : null;
        }

        @Override
        public ImmutableList<ConfigNode> children() {
            ImmutableList.Builder<ConfigNode> result = ImmutableList.builder();

            for (ResourcefulConfigElement child : entry.elements()) {
                result.add(ConfigNode.element(path, child));
            }

            return result.build();
        }
    }

    record ListNode(
            ConfigPath path,
            ResourcefulConfigEntryElement element,
            ResourcefulConfigListEntry entry,
            @Nullable Field field,
            Optional<Object> owner
    ) implements EntryNode {
        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }

        public Class<?> elementType() {
            return entry.objectType();
        }
    }

    record CustomEntry(
            ConfigPath path,
            ResourcefulConfigEntryElement element,
            ResourcefulConfigEntry entry,
            @Nullable Field field,
            Optional<Object> owner
    ) implements EntryNode {
        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }
    }

    record Separator(
            ConfigPath path,
            ResourcefulConfigSeparatorElement element,
            @Nullable Field field,
            Optional<Object> owner
    ) implements ConfigNode {
        @Override
        public @Nullable AnnotatedElement source() {
            return field;
        }

        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }
    }

    record Button(
            ConfigPath path,
            ResourcefulConfigButton element,
            @Nullable Field field,
            Optional<Object> owner
    ) implements ConfigNode {
        @Override
        public @Nullable AnnotatedElement source() {
            return field;
        }

        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }
    }

    record Custom(
            ConfigPath path,
            ResourcefulConfigElement element
    ) implements ConfigNode {
        @Override
        public @Nullable AnnotatedElement source() {
            return null;
        }

        @Override
        public Optional<Object> owner() {
            return Optional.empty();
        }

        @Override
        public ImmutableList<ConfigNode> children() {
            return ImmutableList.of();
        }
    }
}
