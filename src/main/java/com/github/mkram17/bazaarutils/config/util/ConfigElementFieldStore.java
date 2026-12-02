package com.github.mkram17.bazaarutils.config.util;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Maps config elements and {@code ParsedObservableEntry} instances to the {@link Field} they were
 * built from and the owner instance in scope at parse time, so their visibility conditions can be evaluated.
 *
 * @see com.github.mkram17.bazaarutils.mixin.JavaConfigParserMixin
 */
public final class ConfigElementFieldStore {
    private ConfigElementFieldStore() {}

    public record Context(Field field, Optional<Object> owner) {}

    // Parsed elements and entries are records; use identity so equal elements
    // from different fields can still have different visibility conditions.
    private static final Map<Object, Context> REGISTRY = Collections.synchronizedMap(new IdentityHashMap<>());

    public static void put(Object elementOrEntry, Field field, Optional<Object> owner) {
        REGISTRY.put(elementOrEntry, new Context(field, owner));
    }

    public static Optional<Context> get(Object elementOrEntry) {
        return Optional.ofNullable(REGISTRY.get(elementOrEntry));
    }
}
