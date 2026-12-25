package com.github.mkram17.bazaarutils.testsupport.utils.minecraft;

import com.github.mkram17.bazaarutils.testsupport.MinecraftTestSupport;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Shared real {@link ItemStack} and {@link ItemInfo} factories and fluent builder for parser, GUI, and report tests. */
public final class ItemInfoFixtures {
    private ItemInfoFixtures() {}

    // ── Public API ────────────────────────────────────────────────────────

    public static @NotNull Builder item() {
        return new Builder(Items.PAPER);
    }

    public static @NotNull Builder item(@NotNull Item itemType) {
        return new Builder(itemType);
    }

    public static @NotNull ItemStack itemStack(@Nullable String customName, String... loreLines) {
        return itemStack(Items.PAPER, customName, loreLines);
    }

    public static @NotNull ItemStack itemStack(
            @NotNull Item itemType,
            @Nullable String customName,
            String... loreLines
    ) {
        List<Component> lines = loreLines == null || loreLines.length == 0
                ? List.of()
                : Stream.of(loreLines).<Component>map(Component::literal).toList();
        Component name = customName != null ? Component.literal(customName) : null;
        return itemStack(itemType, name, lines);
    }

    public static @NotNull ItemStack itemStack(@Nullable Component customName, @NotNull List<Component> loreLines) {
        return itemStack(Items.PAPER, customName, loreLines);
    }

    public static @NotNull ItemStack itemStack(
            @NotNull Item itemType,
            @Nullable Component customName,
            @NotNull List<Component> loreLines
    ) {
        MinecraftTestSupport.bootstrap();
        ItemStack stack = new ItemStack(itemType);
        if (!loreLines.isEmpty()) {
            stack.set(DataComponents.LORE, new ItemLore(loreLines));
        }
        if (customName != null) {
            stack.set(DataComponents.CUSTOM_NAME, customName);
        }
        return stack;
    }

    public static @NotNull ItemInfo itemInfo(int slotIndex, @Nullable String customName, String... loreLines) {
        return new ItemInfo(slotIndex, itemStack(customName, loreLines));
    }

    public static @NotNull ItemInfo itemInfo(int slotIndex, @Nullable Component customName, @NotNull List<Component> loreLines) {
        return new ItemInfo(slotIndex, itemStack(customName, loreLines));
    }

    // ── Nested Types ──────────────────────────────────────────────────────

    /** Fluent builder for {@link ItemStack} and {@link ItemInfo} test instances. */
    public static final class Builder {
        private final List<Component> lore = new ArrayList<>();
        private final List<ComponentEntry<?>> components = new ArrayList<>();

        private @NotNull Item itemType;
        private @Nullable Component customName;
        private int count = 1;

        private Builder(@NotNull Item itemType) {
            this.itemType = itemType;
        }

        public @NotNull Builder type(@NotNull Item itemType) {
            this.itemType = itemType;
            return this;
        }

        public @NotNull Builder name(@Nullable String customName) {
            this.customName = customName != null ? Component.literal(customName) : null;
            return this;
        }

        public @NotNull Builder name(@Nullable Component customName) {
            this.customName = customName;
            return this;
        }

        public @NotNull Builder lore(String... lines) {
            this.lore.clear();
            if (lines != null) {
                for (String line : lines) {
                    this.lore.add(Component.literal(line));
                }
            }
            return this;
        }

        public @NotNull Builder lore(@NotNull List<Component> lines) {
            this.lore.clear();
            this.lore.addAll(lines);
            return this;
        }

        public @NotNull Builder addLore(@NotNull String line) {
            this.lore.add(Component.literal(line));
            return this;
        }

        public @NotNull Builder addLore(@NotNull Component line) {
            this.lore.add(line);
            return this;
        }

        public @NotNull Builder count(int count) {
            this.count = count;
            return this;
        }

        public <T> @NotNull Builder component(@NotNull DataComponentType<T> type, @NotNull T value) {
            this.components.add(new ComponentEntry<>(type, value));
            return this;
        }

        public @NotNull ItemStack build() {
            MinecraftTestSupport.bootstrap();
            ItemStack stack = new ItemStack(itemType, count);
            if (!lore.isEmpty()) {
                stack.set(DataComponents.LORE, new ItemLore(List.copyOf(lore)));
            }
            if (customName != null) {
                stack.set(DataComponents.CUSTOM_NAME, customName);
            }
            for (ComponentEntry<?> entry : components) {
                entry.apply(stack);
            }
            return stack;
        }

        public @NotNull ItemInfo atSlot(int slotIndex) {
            return new ItemInfo(slotIndex, build());
        }

        private record ComponentEntry<T>(@NotNull DataComponentType<T> type, @NotNull T value) {
            void apply(@NotNull ItemStack stack) {
                stack.set(type, value);
            }
        }
    }
}
