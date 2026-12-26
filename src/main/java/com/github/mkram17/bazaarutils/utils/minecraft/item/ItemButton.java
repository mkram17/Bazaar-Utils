package com.github.mkram17.bazaarutils.utils.minecraft.item;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.SlotAddress;
import com.github.mkram17.bazaarutils.utils.minecraft.item.groups.StateItemGroup;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.AudioSource;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundCue;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundHolder;
import com.github.mkram17.bazaarutils.utils.minecraft.sound.SoundRef;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Optional;

public interface ItemButton extends AbstractItemModifier, SoundHolder {
    Item DEFAULT_ITEM = Items.BARRIER;
    ItemStackTemplate DEFAULT_TEMPLATE = new ItemStackTemplate(DEFAULT_ITEM);

    Holder<SoundEvent> BUTTON_SOUND = SoundEvents.UI_BUTTON_CLICK;
    SoundCue DEFAULT_CLICK_SOUND = SoundCue.ui(BUTTON_SOUND, SoundHolder.DEFAULT_VOLUME);

    EnumSet<SlotZone> TOP_CONTAINER_ONLY = EnumSet.of(SlotZone.TOP_CONTAINER);

    int getSlotIndex();

    ItemRef getItemRef();

    Result onButtonClicked(@NotNull ContainerAction action);

    default @NotNull SlotAddress getSlotAddress() {
        return SlotAddress.fixed(getSlotIndex());
    }

    default boolean acceptsAction(@NotNull ContainerAction action) {
        return action.isClick();
    }

    @Override
    default SoundRef getSoundRef() {
        return SoundRef.of(BUTTON_SOUND);
    }

    @Override
    default AudioSource getAudioSource() {
        return AudioSource.UI;
    }

    @Override
    default boolean isEnabled() {
        return true;
    }

    @Override
    default ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.NAME_PREFIX;
    }

    @Override
    default EnumSet<SlotZone> getSlotZones() {
        return TOP_CONTAINER_ONLY;
    }

    @Override
    default boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return slot != null
                && SlotZone.of(slot, slot.index).isTopContainer()
                && getSlotAddress().contains(slot.getContainerSlot(), slot.container.getContainerSize());
    }

    @Override
    default Optional<ItemStack> stackOverride(ItemStack stack, @Nullable Slot slot) {
        return Optional.of(resolveStack());
    }

    @Override
    default Result onClick(@NotNull ItemStack stack, @NotNull ContainerActionEvent.Pre event) {
        if (event.isDoubleClickBurst() || !acceptsAction(event.getAction())) {
            return Result.CANCELLED;
        }
        return onButtonClicked(event.getAction());
    }

    default void retriggerModifier() {
        ItemModifiers.retrigger(ScreenManager.getInstance().currentOrNull(), getSlotAddress());
    }

    default @NotNull ItemStack resolveStack() {
        return resolveTemplate().create();
    }

    default @NotNull ItemStackTemplate resolveTemplate() {
        return switch (getItemRef()) {
            case ItemRef.Direct(ItemStackTemplate template) -> template;
            case ItemRef.ById(var id) -> resolveId(id.get());
            case ItemRef.Stateful<?> stateful -> resolveStatefulTemplate(stateful);
        };
    }

    private static @NotNull ItemStackTemplate resolveId(@NotNull String rawId) {
        ItemStackTemplate resolved = ItemsRepo.resolveTemplate(rawId);

        return resolved != null ? resolved : DEFAULT_TEMPLATE;
    }

    private static <S> @NotNull ItemStackTemplate resolveStatefulTemplate(@NotNull ItemRef.Stateful<S> stateful) {
        ItemStackTemplate resolved = stateful.source()
                .map(source -> switch (source) {
                    case ItemRef.Direct(ItemStackTemplate template) -> template;
                    case ItemRef.ById(var id) -> resolveId(id.get());
                    case ItemRef.Stateful<?> ignored -> throw new IllegalStateException("Stateful ItemRef cannot nest another Stateful as its source");
                })
                .orElse(DEFAULT_TEMPLATE);

        S state = stateful.state().get();

        for (StateItemGroup<S> group : stateful.groups()) {
            if (group.contains(resolved)) return group.forState(state, resolved);
        }

        return resolved;
    }
}
