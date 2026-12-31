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
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import lombok.Getter;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Multi-item restriction helper backed by a state-computed map of items to triggered rules.
 *
 * <p>Strictly operates on top-container slots and interactions (never player inventory):
 * player-inventory slots share container index space ({@code 0–35}) and are never restricted.
 */
public abstract class MultiRestrictionHelper<T> extends RestrictionHelper<T> {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(MultiRestrictionHelper.class);

    private transient Int2ObjectMap<TrackedItem> trackedBySlot = Int2ObjectMaps.emptyMap();

    @Getter
    private transient Map<ItemInfo, List<RestrictionControl<?>>> computedRestrictions = Map.of();

    public MultiRestrictionHelper(@NotNull String name) {
        super(name);
    }

    @Override
    protected void resetState() {
        super.resetState();
        clearTrackedRestrictions();
    }

    @Override
    protected void onStateLoaded(Optional<T> loaded) {
        clearTrackedRestrictions();

        if (loaded.isEmpty()) {
            LOG.debug("{}: loaded 0 tracked slots", name);
            return;
        }

        Map<ItemInfo, List<RestrictionControl<?>>> computed = computeRestrictions(loaded.get());
        if (computed == null || computed.isEmpty()) {
            LOG.debug("{}: loaded 0 tracked slots", name);
            return;
        }

        Int2ObjectOpenHashMap<TrackedItem> bySlot = new Int2ObjectOpenHashMap<>(computed.size());
        Map<ItemInfo, List<RestrictionControl<?>>> snapshot = new LinkedHashMap<>();

        for (Map.Entry<ItemInfo, List<RestrictionControl<?>>> entry : computed.entrySet()) {
            ItemInfo item = entry.getKey();
            if (item == null) continue;

            List<RestrictionControl<?>> rules = entry.getValue() == null
                    ? List.of()
                    : List.copyOf(entry.getValue());

            TrackedItem tracked = new TrackedItem(item, rules);
            bySlot.put(item.slotIndex(), tracked);
            snapshot.put(item, rules);
        }

        trackedBySlot = bySlot;
        computedRestrictions = Collections.unmodifiableMap(snapshot);

        if (LOG.isDebugEnabled()) {
            List<String> restricted = bySlot.values().stream()
                    .filter(TrackedItem::isRestricted)
                    .map(t -> "slot " + t.item.slotIndex() + " -> " + t.triggeredRestrictors.stream()
                            .map(RestrictionControl::describeRule).toList())
                    .toList();
            LOG.debug("{}: loaded {} tracked slot(s), {} restricted{}",
                    name, bySlot.size(), restricted.size(),
                    restricted.isEmpty() ? "" : " " + restricted);
        }
    }

    @Override
    protected Result handleSlotClicked(@NotNull ContainerActionEvent.Pre event) {
        Slot slot = event.getSlot();
        Optional<TrackedItem> trackedOpt = findTracked(slot);
        if (trackedOpt.isEmpty()) return Result.UNMODIFIED;

        TrackedItem tracked = trackedOpt.get();
        int threshold = getClicksOverride();

        if (tracked.isRestricted() && tracked.clicks < threshold) {
            tracked.clicks++;
            bumpGeneration();

            ItemModifiers.retrigger(slot);
            int remaining = threshold - tracked.clicks;
            T currentState = getState().orElse(null);
            PlayerChat.info(getMessage(currentState, tracked.item, tracked.triggeredRestrictors, remaining));
            LOG.debug("{}: blocked interaction on slot {} ({}/{} clicks; rules={})",
                    name, tracked.item.slotIndex(), tracked.clicks, threshold,
                    tracked.triggeredRestrictors.stream().map(RestrictionControl::describeRule).toList());

            return Result.CANCELLED;
        }

        if (tracked.isRestricted()) {
            LOG.debug("{}: override threshold reached on slot {} ({}) — action proceeding",
                    name, tracked.item.slotIndex(), threshold);
        } else {
            LOG.debug("{}: unrestricted interaction on slot {} — action proceeding",
                    name, tracked.item.slotIndex());
        }
        return Result.UNMODIFIED;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return findTracked(slot)
                .filter(this::hasRemainingSafetyClicks)
                .isPresent();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return findTracked(slot).isPresent();
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        return findTracked(slot)
                .map(tracked -> appendRestrictionDebugTooltip(
                        tooltip,
                        tracked.isRestricted(),
                        tracked.clicks,
                        tracked.triggeredRestrictors))
                .orElse(Result.UNMODIFIED);
    }

    @Override
    public Result modifyLore(
            ItemStack stack,
            List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        return findTracked(slot)
                .filter(this::hasRemainingSafetyClicks)
                .map(tracked -> applySafetyClicksLore(lore, remainingClicks(tracked)))
                .orElse(Result.UNMODIFIED);
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        return findTracked(slot)
                .filter(this::hasRemainingSafetyClicks)
                .flatMap(entry -> safetyClicksPatch(remainingClicks(entry)));
    }

    /**
     * Computes the per-item triggered restrictions from the loaded screen state.
     *
     * <p>An entry with an empty restrictor list is treated as tracked-but-clear: clicks are not
     * blocked, while debug tooltips still display a {@code clear} status for that item.
     */
    protected abstract Map<ItemInfo, List<RestrictionControl<?>>> computeRestrictions(@NotNull T state);

    public int getClicks(int slotIndex) {
        TrackedItem tracked = trackedBySlot.get(slotIndex);
        return tracked != null ? tracked.clicks : 0;
    }

    protected @NotNull String getMessage(
            @Nullable T state,
            @NotNull ItemInfo item,
            @NotNull List<RestrictionControl<?>> triggeredRestrictors,
            int remainingClicks) {
        return formatMessage(triggeredRestrictors, remainingClicks);
    }

    private void clearTrackedRestrictions() {
        trackedBySlot = Int2ObjectMaps.emptyMap();
        computedRestrictions = Map.of();
    }

    private int remainingClicks(@NotNull TrackedItem tracked) {
        return getClicksOverride() - tracked.clicks;
    }

    private boolean hasRemainingSafetyClicks(@NotNull TrackedItem tracked) {
        return tracked.isRestricted() && remainingClicks(tracked) > 0;
    }

    private @NotNull Optional<TrackedItem> findTracked(@Nullable Slot slot) {
        if (slot == null || !SlotZone.of(slot, slot.index).isTopContainer()) return Optional.empty();

        return Optional.ofNullable(trackedBySlot.get(slot.getContainerSlot()));
    }

    private static final class TrackedItem {
        private final ItemInfo item;
        private final List<RestrictionControl<?>> triggeredRestrictors;
        private int clicks = 0;

        private TrackedItem(@NotNull ItemInfo item, @NotNull List<RestrictionControl<?>> triggeredRestrictors) {
            this.item = item;
            this.triggeredRestrictors = triggeredRestrictors;
        }

        private boolean isRestricted() {
            return !triggeredRestrictors.isEmpty();
        }
    }
}
