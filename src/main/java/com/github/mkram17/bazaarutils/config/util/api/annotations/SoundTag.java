package com.github.mkram17.bazaarutils.config.util.api.annotations;

import org.jspecify.annotations.NullMarked;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Scopes the sound picker for a {@code @ConfigOption.Renderer("bazaarutils:sound")} field.
 * Values may be path prefixes ({@code "ui"}, {@code "block.note_block"}), namespaces
 * ({@code "bazaarutils:"}), or namespaced prefixes ({@code "minecraft:entity.experience_orb"}).
 */
@NullMarked
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface SoundTag {
    String[] value();
}
