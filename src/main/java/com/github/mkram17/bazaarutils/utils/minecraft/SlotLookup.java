package com.github.mkram17.bazaarutils.utils.minecraft;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarSlots;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerQuery;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public class SlotLookup {
    public static @NotNull ItemInfo getInventoryItem(@NotNull Container inventory, int chestSlot) {
        return new ItemInfo(chestSlot, inventory.getItem(chestSlot));
    }

    public static @NotNull Optional<ItemInfo> getInventoryItem(@NotNull Container inventory, @NotNull BazaarSlots.BazaarSlot slot) {
        return slot.query(inventory)
                .first(inventory)
                .filter(item -> !item.isEmpty());
    }

    public static @NotNull Optional<Integer> getInventorySlotFromItemStack(@NotNull Container inventory, @NotNull ItemStack wanted) {
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            ItemStack item = inventory.getItem(i);

            if (item.isEmpty()) continue;

            if (item == wanted || (ItemStack.isSameItem(item, wanted) && item.getCount() == wanted.getCount())) {
                return Optional.of(i);
            }
        }

        return Optional.empty();
    }

    public static @NotNull Optional<Integer> findScreenSlotByProductId(@NotNull String productId) {
        return ScreenManager.getInstance()
                .current()
                .flatMap(context -> context.as(ContainerScreen.class))
                .flatMap(screen -> {
                    int containerSize = screen.getMenu().getContainer().getContainerSize();
                    List<ItemStack> mainStacks = Objects.requireNonNull(Minecraft.getInstance().player)
                            .getInventory().getNonEquipmentItems();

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

                        return Optional.of(screenSlot);
                    }

                    return Optional.empty();
                });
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


    @FunctionalInterface
    public interface IndexReference {
        ContainerQuery query(@NotNull Container container);

        static @NotNull IndexReference fixed(int index) {
            return ignored -> ContainerQuery.at(index);
        }

        static @NotNull IndexReference negativeOffset(int delta) {
            return container -> ContainerQuery.at(container.getContainerSize() - 1 - delta);
        }

        static @NotNull IndexReference range(int min, int max) {
            return ignored -> ContainerQuery.range(min, max);
        }
    }
}
