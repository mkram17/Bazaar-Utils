package com.github.mkram17.bazaarutils.config.util;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.jspecify.annotations.NullMarked;

import java.lang.reflect.Field;
import java.util.Optional;

/**
 * Maps config elements and {@code ParsedObservableEntry} instances to the {@link Field} they were
 * built from and the owner instance in scope at parse time, so their visibility conditions can be evaluated.
 *
 * @see com.github.mkram17.bazaarutils.mixin.JavaConfigParserMixin
 */
@NullMarked
public final class ConfigElementFieldStore {
    private ConfigElementFieldStore() {}

    public record Context(Field field, Optional<Object> owner) {}

    // Weak keys use identity equality (==) and avoid retaining parsed config entries indefinitely.
    private static final Cache<Object, Context> REGISTRY = CacheBuilder.newBuilder()
            .weakKeys()
            .build();

    public static void put(Object elementOrEntry, Field field, Optional<Object> owner) {
        REGISTRY.put(elementOrEntry, new Context(field, owner));
    }

    public static Optional<Context> get(Object elementOrEntry) {
        return Optional.ofNullable(REGISTRY.getIfPresent(elementOrEntry));
    }
}
