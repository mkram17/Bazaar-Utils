package com.github.mkram17.bazaarutils.testsupport.utils.minecraft.item.modifier;

import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;

import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/** Configurable {@link AbstractItemModifier} builder for modifier pipeline tests. */
public final class StubModifier implements AbstractItemModifier {
    private final int priority;
    private final @NotNull BooleanSupplier enabled;
    private final @NotNull Collection<SlotZone> slotZones;
    private final @NotNull ScreenMatcher<BazaarScreenType> screenConstraints;
    private final @NotNull BazaarScreenType[] targetScreens;
    private final @NotNull ModifyIndicator.IndicatorPlacement indicatorPlacement;
    private final boolean applies;
    private final @Nullable Item itemOverride;
    private final @Nullable ItemStack stackOverride;
    private final @Nullable ItemStack backgroundItem;
    private final @Nullable Component nameOverride;
    private final @Nullable Component itemCountOverride;
    private final @Nullable Integer borderColor;
    private final @Nullable Integer backgroundColor;
    private final @Nullable Integer foregroundColor;
    private final @Nullable DataComponentPatch patchComponents;
    private final @Nullable Function<List<Component>, Result> loreModifier;
    private final @Nullable Function<List<ClientTooltipComponent>, Result> componentAppender;
    private final @Nullable Function<ContainerActionEvent.Pre, Result> clickHandler;
    private final @Nullable Consumer<ItemStack> onApply;

    private StubModifier(@NotNull Builder builder) {
        this.priority = builder.priority;
        this.enabled = builder.enabled;
        this.slotZones = builder.slotZones;
        this.screenConstraints = builder.screenConstraints;
        this.targetScreens = builder.targetScreens;
        this.indicatorPlacement = builder.indicatorPlacement;
        this.applies = builder.applies;
        this.itemOverride = builder.itemOverride;
        this.stackOverride = builder.stackOverride;
        this.backgroundItem = builder.backgroundItem;
        this.nameOverride = builder.nameOverride;
        this.itemCountOverride = builder.itemCountOverride;
        this.borderColor = builder.borderColor;
        this.backgroundColor = builder.backgroundColor;
        this.foregroundColor = builder.foregroundColor;
        this.patchComponents = builder.patchComponents;
        this.loreModifier = builder.loreModifier;
        this.componentAppender = builder.componentAppender;
        this.clickHandler = builder.clickHandler;
        this.onApply = builder.onApply;
    }

    public static @NotNull Builder builder() {
        return new Builder();
    }

    @Override
    public int getPriority() {
        return priority;
    }

    @Override
    public boolean isEnabled() {
        return enabled.getAsBoolean();
    }

    @Override
    public @NotNull Collection<SlotZone> getSlotZones() {
        return slotZones;
    }

    @Override
    public @NotNull ScreenMatcher<BazaarScreenType> screenConstraints() {
        return screenConstraints;
    }

    @Override
    public @NotNull BazaarScreenType @NotNull [] getTargetScreens() {
        return targetScreens;
    }

    @Override
    public @NotNull ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return indicatorPlacement;
    }

    @Override
    public boolean appliesTo(@NotNull ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        if (onApply != null) {
            onApply.accept(stack);
        }

        return applies;
    }

    @Override
    public @NotNull Optional<Item> itemOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(itemOverride);
    }

    @Override
    public @NotNull Optional<ItemStack> stackOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(stackOverride);
    }

    @Override
    public @NotNull Optional<ItemStack> backgroundItem(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(backgroundItem);
    }

    @Override
    public @NotNull Optional<Component> nameOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(nameOverride);
    }

    @Override
    public @NotNull Optional<Component> itemCountOverride(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(itemCountOverride);
    }

    @Override
    public @NotNull OptionalInt borderColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return borderColor != null ? OptionalInt.of(borderColor) : OptionalInt.empty();
    }

    @Override
    public @NotNull OptionalInt backgroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return backgroundColor != null ? OptionalInt.of(backgroundColor) : OptionalInt.empty();
    }

    @Override
    public @NotNull OptionalInt foregroundColor(@NotNull ItemStack stack, @Nullable Slot slot) {
        return foregroundColor != null ? OptionalInt.of(foregroundColor) : OptionalInt.empty();
    }

    @Override
    public @NotNull Optional<DataComponentPatch> patchComponents(@NotNull ItemStack stack, @Nullable Slot slot) {
        return Optional.ofNullable(patchComponents);
    }

    @Override
    public @NotNull Result appendComponents(
            @NotNull ItemStack stack,
            @NotNull List<ClientTooltipComponent> components,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return componentAppender != null ? componentAppender.apply(components) : Result.UNMODIFIED;
    }

    @Override
    public @NotNull Result modifyLore(
            @NotNull ItemStack stack,
            @NotNull List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return loreModifier != null ? loreModifier.apply(lore) : Result.UNMODIFIED;
    }

    @Override
    public @NotNull Result onClick(@NotNull ItemStack stack, @NotNull ContainerActionEvent.Pre event) {
        return clickHandler != null ? clickHandler.apply(event) : Result.UNMODIFIED;
    }

    // ── Builder ───────────────────────────────────────────────────────────

    public static final class Builder {
        private int priority = Priority.NORMAL;
        private BooleanSupplier enabled = () -> true;
        private Collection<SlotZone> slotZones = SlotZone.SLOTS;
        private ScreenMatcher<BazaarScreenType> screenConstraints = ScreenMatcher.any(BazaarScreenType.class);
        private BazaarScreenType[] targetScreens = new BazaarScreenType[0];
        private ModifyIndicator.IndicatorPlacement indicatorPlacement = ModifyIndicator.IndicatorPlacement.LORE_LINE;
        private boolean applies = true;
        private @Nullable Item itemOverride;
        private @Nullable ItemStack stackOverride;
        private @Nullable ItemStack backgroundItem;
        private @Nullable Component nameOverride;
        private @Nullable Component itemCountOverride;
        private @Nullable Integer borderColor;
        private @Nullable Integer backgroundColor;
        private @Nullable Integer foregroundColor;
        private @Nullable DataComponentPatch patchComponents;
        private @Nullable Function<List<Component>, Result> loreModifier;
        private @Nullable Function<List<ClientTooltipComponent>, Result> componentAppender;
        private @Nullable Function<ContainerActionEvent.Pre, Result> clickHandler;
        private @Nullable Consumer<ItemStack> onApply;

        private Builder() {}

        public @NotNull Builder priority(int priority) {
            this.priority = priority;
            return this;
        }

        public @NotNull Builder enabled(boolean enabled) {
            this.enabled = () -> enabled;
            return this;
        }

        public @NotNull Builder enabled(@NotNull BooleanSupplier enabled) {
            this.enabled = enabled;
            return this;
        }

        public @NotNull Builder slotZones(@NotNull Collection<SlotZone> slotZones) {
            this.slotZones = slotZones;
            return this;
        }

        public @NotNull Builder screenConstraints(@NotNull ScreenMatcher<BazaarScreenType> screenConstraints) {
            this.screenConstraints = screenConstraints;
            return this;
        }

        public @NotNull Builder targetScreens(@NotNull BazaarScreenType... targetScreens) {
            this.targetScreens = targetScreens;
            return this;
        }

        public @NotNull Builder indicatorPlacement(@NotNull ModifyIndicator.IndicatorPlacement indicatorPlacement) {
            this.indicatorPlacement = indicatorPlacement;
            return this;
        }

        public @NotNull Builder applies(boolean applies) {
            this.applies = applies;
            return this;
        }

        public @NotNull Builder itemOverride(@Nullable Item itemOverride) {
            this.itemOverride = itemOverride;
            return this;
        }

        public @NotNull Builder stackOverride(@Nullable ItemStack stackOverride) {
            this.stackOverride = stackOverride;
            return this;
        }

        public @NotNull Builder backgroundItem(@Nullable ItemStack backgroundItem) {
            this.backgroundItem = backgroundItem;
            return this;
        }

        public @NotNull Builder nameOverride(@Nullable Component nameOverride) {
            this.nameOverride = nameOverride;
            return this;
        }

        public @NotNull Builder itemCountOverride(@Nullable Component itemCountOverride) {
            this.itemCountOverride = itemCountOverride;
            return this;
        }

        public @NotNull Builder borderColor(@Nullable Integer borderColor) {
            this.borderColor = borderColor;
            return this;
        }

        public @NotNull Builder backgroundColor(@Nullable Integer backgroundColor) {
            this.backgroundColor = backgroundColor;
            return this;
        }

        public @NotNull Builder foregroundColor(@Nullable Integer foregroundColor) {
            this.foregroundColor = foregroundColor;
            return this;
        }

        public @NotNull Builder patchComponents(@Nullable DataComponentPatch patchComponents) {
            this.patchComponents = patchComponents;
            return this;
        }

        public @NotNull Builder modifyLore(@NotNull Function<List<Component>, Result> loreModifier) {
            this.loreModifier = loreModifier;
            return this;
        }

        public @NotNull Builder appendComponents(@NotNull Function<List<ClientTooltipComponent>, Result> componentAppender) {
            this.componentAppender = componentAppender;
            return this;
        }

        public @NotNull Builder onClick(@NotNull Function<ContainerActionEvent.Pre, Result> clickHandler) {
            this.clickHandler = clickHandler;
            return this;
        }

        public @NotNull Builder onApply(@NotNull Consumer<ItemStack> onApply) {
            this.onApply = onApply;
            return this;
        }

        public @NotNull StubModifier build() {
            return new StubModifier(this);
        }
    }
}
