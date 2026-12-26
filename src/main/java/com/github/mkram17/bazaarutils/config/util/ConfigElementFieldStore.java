package com.github.mkram17.bazaarutils.config.util;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import org.jetbrains.annotations.NotNull;

import java.lang.reflect.Field;
import java.util.Optional;

/**
 * Maps config elements and {@code ParsedObservableEntry} instances to the {@link Field} they were
 * built from and the owner instance in scope at parse time, so their visibility conditions can be evaluated.
 *
 * @see com.github.mkram17.bazaarutils.mixin.JavaConfigParserMixin
 */
public final class ConfigElementFieldStore {
    private ConfigElementFieldStore() {}

    public record Context(@NotNull Field field, @NotNull Optional<Object> owner) {}

    // Weak keys use identity equality (==) and avoid retaining parsed config entries indefinitely.
    private static final Cache<Object, Context> REGISTRY = CacheBuilder.newBuilder()
            .weakKeys()
            .build();

    public static void put(@NotNull Object elementOrEntry, @NotNull Field field, @NotNull Optional<Object> owner) {
        REGISTRY.put(elementOrEntry, new Context(field, owner));
    }

    public static @NotNull Optional<Context> get(@NotNull Object elementOrEntry) {
        return Optional.ofNullable(REGISTRY.getIfPresent(elementOrEntry));
    }
}
