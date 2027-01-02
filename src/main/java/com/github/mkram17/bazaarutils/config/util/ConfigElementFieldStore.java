package com.github.mkram17.bazaarutils.config.util;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.teamresourceful.resourcefulconfig.api.types.ResourcefulConfigElement;
import com.teamresourceful.resourcefulconfig.api.types.elements.ResourcefulConfigEntryElement;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigEntry;
import com.teamresourceful.resourcefulconfig.api.types.entries.ResourcefulConfigFieldBackedValueEntry;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Field;
import java.util.Optional;

/**
 * Weak identity-keyed metadata bridge populated by {@code JavaConfigParserMixin} for
 * ResourcefulConfig runtime objects that discard their declaring {@link AnnotatedElement}
 * ({@code ParsedConfig}/{@code ParsedCategory} classes, {@code ParsedSeparator},
 * {@code ParsedButtonElement}, and {@code ParsedObservableEntry}).
 *
 * @see com.github.mkram17.bazaarutils.mixins.compat.resourcefulconfig.JavaConfigParserMixin
 */
@NullMarked
public final class ConfigElementFieldStore {
    private static final ScopedValue<Object> OBJECT_SCOPE = ScopedValue.newInstance();

    // Weak keys use identity equality (==) and avoid retaining ephemeral parsed entries
    // (e.g. ParsedListEntry#get rebuilds ParsedListObjectEntry elements on each access).
    private static final Cache<Object, Context> REGISTRY = CacheBuilder.newBuilder()
            .weakKeys()
            .build();

    private ConfigElementFieldStore() {}

    public record Context(AnnotatedElement source, Optional<Object> owner) {
        public @Nullable Field field() {
            return source instanceof Field f ? f : null;
        }

        public @Nullable Class<?> backingClass() {
            return source instanceof Class<?> c ? c : null;
        }
    }

    /** Runs {@code action} with {@code owner} bound as the active {@code @ConfigObject} parse scope. */
    public static void withOwner(Object owner, Runnable action) {
        ScopedValue.where(OBJECT_SCOPE, owner).run(action);
    }

    /** Records {@code elementOrEntry} against {@code field} and whatever {@code @ConfigObject} owner is currently in scope. */
    public static void putScoped(Object elementOrEntry, Field field) {
        Optional<Object> owner = OBJECT_SCOPE.isBound()
                ? Optional.ofNullable(OBJECT_SCOPE.get())
                : Optional.empty();

        put(elementOrEntry, field, owner);
    }

    public static void put(Object key, AnnotatedElement source, Optional<Object> owner) {
        REGISTRY.put(key, new Context(source, owner));
    }

    public static Optional<Context> get(Object key) {
        return Optional.ofNullable(REGISTRY.getIfPresent(key));
    }

    /**
     * Resolves declaring {@link AnnotatedElement} and {@code @ConfigObject} owner metadata for
     * {@code element} directly from {@link ResourcefulConfigFieldBackedValueEntry} when available,
     * falling back to the parse-time identity registry.
     */
    public static Optional<Context> resolve(ResourcefulConfigElement element) {
        if (element instanceof ResourcefulConfigEntryElement entryElement) {
            ResourcefulConfigEntry entry = entryElement.entry();
            if (entry instanceof ResourcefulConfigFieldBackedValueEntry backed) {
                return Optional.of(new Context(backed.field(), Optional.ofNullable(backed.instance())));
            }

            return get(entry);
        }

        return get(element);
    }
}
