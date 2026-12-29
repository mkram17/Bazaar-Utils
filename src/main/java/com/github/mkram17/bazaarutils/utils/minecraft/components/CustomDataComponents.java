package com.github.mkram17.bazaarutils.utils.minecraft.components;

import com.github.mkram17.bazaarutils.BazaarUtils;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import org.jetbrains.annotations.NotNull;

/**
 * Unregistered client-only {@link DataComponentType} keys for Bazaar-Utils visual item patches.
 */
public final class CustomDataComponents {
    public static final @NotNull DataComponentType<CustomSize> CUSTOM_SIZE = create("custom_size");
    public static final @NotNull DataComponentType<Unit> SLOT_SELECTOR_LOCKED = create("slot_selector_locked");

    private CustomDataComponents() {}

    private static <T> @NotNull DataComponentType<T> create(@NotNull String id) {
        return new ClientDataComponentType<>(Identifier.fromNamespaceAndPath(BazaarUtils.MOD_ID, id));
    }
}
