package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.OptionalInt;

/**
 * Bazaar-domain inventory lookup helpers (kept out of {@code utils.minecraft}
 * so the Minecraft layer stays free of {@code utils.bazaar} dependencies).
 */
public final class BazaarInventoryLookup {
    private BazaarInventoryLookup() {}

    public static @NotNull OptionalInt findScreenSlotByProductId(@NotNull String productId) {
        ContainerScreen screen = ScreenManager.getInstance()
                .current()
                .flatMap(context -> context.as(ContainerScreen.class))
                .orElse(null);
        if (screen == null) return OptionalInt.empty();

        var client = Minecraft.getInstance();
        var player = client != null ? client.player : null;
        if (player == null) return OptionalInt.empty();
        int containerSize = screen.getMenu().getContainer().getContainerSize();
        List<ItemStack> mainStacks = player.getInventory().getNonEquipmentItems();

        for (int i = 0; i < mainStacks.size(); i++) {
            ItemStack stack = mainStacks.get(i);

            boolean matches = !stack.isEmpty()
                    && ProductInfo.fromItemStack(stack)
                    .map(info -> info.getProductId().equals(productId))
                    .orElse(false);

            if (!matches) continue;

            int screenSlot = (i < 9)
                    ? containerSize + 27 + i
                    : containerSize + (i - 9);

            return OptionalInt.of(screenSlot);
        }

        return OptionalInt.empty();
    }

    /**
     * Computes how many additional units of {@code productId} fit into {@code inventory}'s
     * non-equipment slots, using {@code referenceStack.getMaxStackSize()} as the stack limit.
     */
    public static int remainingInventoryCapacity(
            @NotNull Inventory inventory,
            @NotNull ItemStack referenceStack,
            @NotNull String productId) {
        int maxStackSize = Math.max(1, referenceStack.getMaxStackSize());
        int capacity = 0;

        for (ItemStack stack : inventory.getNonEquipmentItems()) {
            if (stack.isEmpty()) {
                capacity += maxStackSize;
            } else {
                boolean sameProduct = ProductInfo.fromItemStack(stack)
                        .map(info -> info.getProductId().equals(productId))
                        .orElse(false);

                if (sameProduct) {
                    capacity += Math.max(0, maxStackSize - stack.getCount());
                }
            }
        }

        return capacity;
    }
}
