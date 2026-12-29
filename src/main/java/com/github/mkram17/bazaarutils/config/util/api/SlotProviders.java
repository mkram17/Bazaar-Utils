package com.github.mkram17.bazaarutils.config.util.api;

import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemButton;

import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Unit;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.component.TooltipDisplay;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

@NullMarked
public final class SlotProviders {
    private static final Map<String, SlotProvider> REGISTRY = new HashMap<>();

    private SlotProviders() {}

    public static void register(String key, SlotProvider provider) {
        REGISTRY.put(key, provider);
    }

    public static void registerDynamic(
            String key,
            Supplier<List<? extends ItemButton>> entries,
            SlotProvider provider
    ) {
        register(key, (slotIndex, selectedSlotIndex) -> {
            Optional<? extends ItemButton> occupant = entries.get().stream()
                    .filter(entry -> entry.getSlotIndex() == slotIndex)
                    .findFirst();

            if (occupant.isPresent()) {
                int occupantIndex = entries.get().indexOf(occupant.get()) + 1;

                boolean isSelf = occupant.get().getSlotIndex() == selectedSlotIndex;

                return template(occupant.get().resolveTemplate())
                        .named(isSelf
                                ? "Currently selected slot"
                                : "Slot taken by Button #" + occupantIndex
                        )
                        .locked()
                        .build();
            }

            return provider.getTemplate(slotIndex, selectedSlotIndex);
        });
    }

    public static SlotProvider get(@Nullable String key) {
        if (key == null || key.isEmpty()) return (slotIndex, selectedSlotIndex) -> null;

        return REGISTRY.getOrDefault(key, (slotIndex, selectedSlotIndex) -> null);
    }

    public static boolean isLocked(@Nullable ItemStackTemplate template) {
        return template != null
                && template.components().get(
                        DataComponentMap.EMPTY,
                        CustomDataComponents.SLOT_SELECTOR_LOCKED
                ) != null;
    }

    public static TemplateBuilder template(Item item) {
        return new TemplateBuilder(item.builtInRegistryHolder(), 1, null);
    }

    public static TemplateBuilder template(ItemStackTemplate source) {
        return new TemplateBuilder(source.item(), source.count(), source);
    }

    public static TemplateBuilder template(Item item, int count) {
        return new TemplateBuilder(item.builtInRegistryHolder(), count, null);
    }

    @SuppressWarnings("unchecked")
    private static <T> void copyPatchEntry(
            DataComponentPatch.Builder builder,
            Map.Entry<DataComponentType<?>, Optional<?>> entry
    ) {
        DataComponentType<T> type = (DataComponentType<T>) entry.getKey();
        Optional<?> value = entry.getValue();
        if (value.isPresent()) {
            builder.set(type, (T) value.get());
        } else {
            builder.remove(type);
        }
    }

    public static final class TemplateBuilder {
        private final Holder<Item> item;
        private final int count;
        private final @Nullable ItemStackTemplate source;
        private @Nullable String name = null;
        private boolean locked = false;
        private boolean hideTooltip = false;

        private TemplateBuilder(Holder<Item> item, int count, @Nullable ItemStackTemplate source) {
            this.item = item;
            this.count = count;
            this.source = source;
        }

        public TemplateBuilder named(String name) {
            this.name = name;
            return this;
        }

        public TemplateBuilder locked() {
            this.locked = true;
            return this;
        }

        public TemplateBuilder hideTooltip() {
            this.hideTooltip = true;
            return this;
        }

        public ItemStackTemplate build() {
            DataComponentPatch.Builder patchBuilder = DataComponentPatch.builder();
            if (source != null) {
                for (Map.Entry<DataComponentType<?>, Optional<?>> entry : source.components().entrySet()) {
                    copyPatchEntry(patchBuilder, entry);
                }
            }

            if (name != null) {
                patchBuilder.set(DataComponents.CUSTOM_NAME, Component.literal(name));
            }

            if (locked) {
                patchBuilder.set(CustomDataComponents.SLOT_SELECTOR_LOCKED, Unit.INSTANCE);
            }

            if (hideTooltip) {
                TooltipDisplay existing = source != null
                        ? source.components().get(DataComponentMap.EMPTY, DataComponents.TOOLTIP_DISPLAY)
                        : null;
                patchBuilder.set(
                        DataComponents.TOOLTIP_DISPLAY,
                        new TooltipDisplay(true, existing != null ? existing.hiddenComponents() : new LinkedHashSet<>())
                );
            }

            return new ItemStackTemplate(item, count, patchBuilder.build());
        }
    }
}
