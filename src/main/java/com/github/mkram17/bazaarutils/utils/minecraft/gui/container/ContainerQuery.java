package com.github.mkram17.bazaarutils.utils.minecraft.gui.container;

import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.LoreParser;

import net.minecraft.advancements.predicates.MinMaxBounds;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

@NullMarked
public class ContainerQuery {
    private final MinMaxBounds.Ints slotRange;
    private final Predicate<ItemStack> filter;

    private ContainerQuery(MinMaxBounds.Ints slotRange, Predicate<ItemStack> filter) {
        this.slotRange = slotRange;
        this.filter = filter;
    }

    public static ContainerQuery at(int slot) {
        return new ContainerQuery(MinMaxBounds.Ints.exactly(slot), item -> true);
    }

    public static ContainerQuery range(int minInclusive, int maxInclusive) {
        return new ContainerQuery(MinMaxBounds.Ints.between(minInclusive, maxInclusive), item -> true);
    }

    public ContainerQuery itemType(Item... wanted) {
        return chain(filter.and(stack -> {
            Item item = stack.getItem();

            for (Item type : wanted) {
                if (item == type) return true;
            }

            return false;
        }));
    }

    public ContainerQuery withCustomName(String... allowed) {
        return chain(filter.and(stack -> {
            Component data = stack.get(DataComponents.CUSTOM_NAME);
            if (data != null) {
                for (String name : allowed) {
                    if (data.getString().contains(name)) return true;
                }
            }

            return false;
        }));
    }

    public ContainerQuery withLore(String lore) {
        return chain(filter.and(stack -> LoreParser.joined(stack).contains(lore)));
    }

    /** Returns {@code true} when {@code stack} is non-empty and satisfies this query's item filter. */
    public boolean matchesStack(ItemStack stack) {
        return !stack.isEmpty() && filter.test(stack);
    }

    public Optional<ItemInfo> first(Container inventory) {
        int invSize = inventory.getContainerSize();
        int min = Math.max(0, slotRange.min().orElse(0));
        int max = Math.min(invSize - 1, slotRange.max().orElse(invSize - 1));
        for (int i = min; i <= max; i++) {
            ItemInfo item = new ItemInfo(i, inventory.getItem(i));
            if (!item.itemStack().isEmpty() && filter.test(item.itemStack())) {
                return Optional.of(item);
            }
        }

        return Optional.empty();
    }

    public List<ItemInfo> all(Container inventory) {
        int invSize = inventory.getContainerSize();
        int min = Math.max(0, slotRange.min().orElse(0));
        int max = Math.min(invSize - 1, slotRange.max().orElse(invSize - 1));
        List<ItemInfo> out = new ArrayList<>();

        for (int i = min; i <= max; i++) {
            ItemInfo item = new ItemInfo(i, inventory.getItem(i));
            if (!item.itemStack().isEmpty() && filter.test(item.itemStack())) {
                out.add(item);
            }
        }

        return out;
    }

    private ContainerQuery chain(Predicate<ItemStack> newFilter) {
        return new ContainerQuery(slotRange, newFilter);
    }
}
