package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import lombok.Getter;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

public abstract class SingleRestrictionHelper<T extends SingleRestrictionHelper.RestrictionState> extends RestrictionHelper<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SingleRestrictionHelper.class);

    public interface RestrictionState {
        @NotNull
        ItemInfo targetItem();
        @NotNull
        List<RestrictionControl<?>> triggeredRestrictors();
    }

    @Getter
    private transient int clicks = 0;
    private transient boolean isRestricted = true;

    public SingleRestrictionHelper(@NotNull String name) {
        super(name);
    }

    @Override
    protected void resetState() {
        super.resetState();
        clicks = 0;
        isRestricted = true;
    }

    @Override
    protected void onStateLoaded(Optional<T> loaded) {
        isRestricted = loaded.map(currentState -> !currentState.triggeredRestrictors().isEmpty()).orElse(true);
        clicks = 0;

        if (LOG.isDebugEnabled()) {
            if (loaded.isEmpty()) {
                LOG.debug("{}: state empty — fail-closed restricted", name);
            } else {
                T current = loaded.get();
                if (!isRestricted) {
                    LOG.debug("{}: loaded slot {} — unrestricted", name, current.targetItem().slotIndex());
                } else {
                    LOG.debug("{}: loaded slot {} — restricted (rules={})",
                            name, current.targetItem().slotIndex(),
                            current.triggeredRestrictors().stream().map(RestrictionControl::describeRule).toList());
                }
            }
        }
    }

    @Override
    protected void handleSlotClicked(SlotInteractionEvent event) {
        boolean isRestrictedSlot = getState().map(RestrictionState::targetItem)
                .map(info -> info.slotIndex() == event.getSlot().getContainerSlot())
                .orElse(false);

        if (!isRestrictedSlot) return;

        if (isRestricted && clicks < getClicksOverride()) {
            clicks++;

            // Refresh the "Safety clicks remaining" lore now that the count changed.
            retriggerSlotModifier(event.getSlot());
            T currentState = getState().get();
            PlayerChat.info(getMessage(currentState));
            LOG.debug("{}: blocked sell ({}/{} clicks; rules={})",
                    name, clicks, getClicksOverride(),
                    currentState.triggeredRestrictors().stream().map(RestrictionControl::describeRule).toList());

            event.cancel();
            return;
        }

        if (isRestricted) {
            LOG.debug("{}: override threshold reached ({}) — action proceeding", name, getClicksOverride());
        } else {
            LOG.debug("{}: unrestricted sell — action proceeding", name);
        }
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return false;

        return slot != null && !(slot.container instanceof Inventory) && getState()
                .map(RestrictionState::targetItem)
                .map(info -> info.slotIndex() == slot.getContainerSlot())
                .orElse(false);
    }

    @Override
    public boolean appliesTo(ItemStack stack) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return false;

        return matchesTargetStack(stack, null);
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable ScreenContext context) {
        return matchesTargetStack(stack, context);
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable ScreenContext context) {
        List<RestrictionControl<?>> triggered = getState()
                .map(RestrictionState::triggeredRestrictors)
                .orElse(null);

        return appendRestrictionDebugTooltip(tooltip, isRestricted, clicks, triggered);
    }

    private boolean matchesTargetStack(@NotNull ItemStack stack, @Nullable ScreenContext context) {
        return getState().map(RestrictionState::targetItem)
                .flatMap(info -> findContainerSlot(stack, context)
                        .map(slot -> slot.getContainerSlot() == info.slotIndex()))
                .orElse(false);
    }

    @Override
    public Result modifyLore(ItemStack stack, List<Component> lore, @Nullable Result previous, @Nullable ScreenContext context) {
        if (!isRestricted) return Result.UNMODIFIED;

        return applySafetyClicksLore(lore, getClicksOverride() - getClicks());
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        if (!isRestricted) return Optional.empty();

        return safetyClicksPatch(getClicksOverride() - getClicks());
    }

    protected @NotNull String getMessage(@NotNull T state) {
        return formatMessage(state.triggeredRestrictors(), getClicksOverride() - getClicks());
    }
}
