package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.BazaarUtils;

import net.minecraft.core.component.DataComponentType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import org.jspecify.annotations.NullMarked;

/**
 * Unregistered client-only {@link DataComponentType} keys for Bazaar-Utils visual item patches.
 */
@NullMarked
public final class CustomDataComponents {
    public static final DataComponentType<CustomSize> CUSTOM_SIZE = create("custom_size");
    public static final DataComponentType<Unit> SLOT_SELECTOR_LOCKED = create("slot_selector_locked");

    private CustomDataComponents() {}

    private static <T> DataComponentType<T> create(String id) {
        return new ClientDataComponentType<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, id));
    }
}
