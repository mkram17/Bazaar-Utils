package com.github.mkram17.bazaarutils.config.util.api.annotations;

import com.github.mkram17.bazaarutils.config.util.api.ConfigNode;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.function.Predicate;

/**
 * Marks a {@code @Config} root, {@code @Category} class, {@code @ConfigObject} type,
 * or individual {@code @ConfigEntry} field (value, {@code Observable}, object, or list)
 * to be skipped during a full config reset.
 */
@NullMarked
@Target({ ElementType.TYPE, ElementType.FIELD })
@Retention(RetentionPolicy.RUNTIME)
public @interface PreserveOnReset {
    /** Matches any {@link ConfigNode} whose declaration or backing object/list element type carries {@link PreserveOnReset}. */
    Predicate<ConfigNode> PREDICATE = node -> switch (node) {
        case ConfigNode.ObjectNode obj -> {
            Class<?> objectType = obj.objectType();
            yield obj.isAnnotated(PreserveOnReset.class)
                    || (objectType != null && objectType.isAnnotationPresent(PreserveOnReset.class));
        }
        case ConfigNode.ListNode list ->
                list.isAnnotated(PreserveOnReset.class)
                        || list.elementType().isAnnotationPresent(PreserveOnReset.class);
        default -> node.isAnnotated(PreserveOnReset.class);
    };
}
