package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import lombok.Getter;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Optional;

@NullMarked
public abstract class SingleRestrictionHelper<T extends SingleRestrictionHelper.RestrictionState> extends RestrictionHelper<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(SingleRestrictionHelper.class);

    @Getter
    private transient int clicks = 0;
    private transient boolean isRestricted = true;

    public SingleRestrictionHelper(String name) {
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
                LOG.debug("{}: state empty — button absent (no slot restricted)", name);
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
    protected Result handleSlotClicked(ContainerActionEvent.Pre event) {
        Slot slot = event.getSlot();
        if (slot == null) return Result.UNMODIFIED;

        if (!isContainerLoaded()) {
            if (isPreloadRestricted(event.getScreenContext(), slot)) {
                LOG.debug("{}: blocked sell before container loaded (0 clicks burned)", name);
                return Result.CANCELLED;
            }

            return Result.UNMODIFIED;
        }

        T currentState = getState().orElse(null);
        boolean isRestrictedSlot = currentState != null
                && currentState.targetItem().slotIndex() == slot.getContainerSlot();

        if (!isRestrictedSlot) return Result.UNMODIFIED;

        if (isRestricted && clicks < getClicksOverride()) {
            clicks++;
            ItemModifiers.refresh(this);

            PlayerChat.info(getMessage(currentState));
            LOG.debug("{}: blocked sell ({}/{} clicks; rules={})",
                    name, clicks, getClicksOverride(),
                    currentState.triggeredRestrictors().stream().map(RestrictionControl::describeRule).toList());

            return Result.CANCELLED;
        }

        if (isRestricted) {
            LOG.debug("{}: override threshold reached ({}) — action proceeding", name, getClicksOverride());
        } else {
            LOG.debug("{}: unrestricted sell — action proceeding", name);
        }

        return Result.UNMODIFIED;
    }

    /** Identifies the restricted slot before {@code ContainerLoadedEvent} finishes so clicks fail closed. */
    protected boolean matchesPreloadSlot(ScreenContext context, Slot slot) {
        return false;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        if (!isContainerLoaded()) {
            return isPreloadRestricted(context, slot);
        }

        int remaining = getClicksOverride() - getClicks();
        if (!isRestricted || remaining <= 0) return false;

        return matchesTargetSlot(slot);
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return matchesTargetSlot(slot);
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        List<RestrictionControl<?>> triggered = getState()
                .map(RestrictionState::triggeredRestrictors)
                .orElse(null);

        return appendRestrictionDebugTooltip(tooltip, isRestricted, clicks, triggered);
    }

    @Override
    public Result modifyLore(
            ItemStack stack,
            List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        if (!isContainerLoaded() || !isRestricted) return Result.UNMODIFIED;

        return applySafetyClicksLore(lore, getClicksOverride() - getClicks());
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        if (!isContainerLoaded() || !isRestricted) return Optional.empty();

        return safetyClicksPatch(getClicksOverride() - getClicks());
    }

    protected String getMessage(T state) {
        return formatMessage(state.triggeredRestrictors(), getClicksOverride() - getClicks());
    }

    private boolean isPreloadRestricted(@Nullable ScreenContext context, @Nullable Slot slot) {
        return context != null
                && slot != null
                && SlotZone.of(slot, slot.index).isTopContainer()
                && getClicksOverride() > 0
                && !getRestrictors().isEmpty()
                && matchesPreloadSlot(context, slot);
    }

    private boolean matchesTargetSlot(@Nullable Slot slot) {
        return slot != null
                && SlotZone.of(slot, slot.index).isTopContainer()
                && getState()
                        .map(RestrictionState::targetItem)
                        .map(info -> info.slotIndex() == slot.getContainerSlot())
                        .orElse(false);
    }

    public interface RestrictionState {
        ItemInfo targetItem();

        List<RestrictionControl<?>> triggeredRestrictors();
    }
}
