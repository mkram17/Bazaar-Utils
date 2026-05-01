package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.SlotInteractionEvent;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.events.predicates.OnlyWhenEnabled;
import com.github.mkram17.bazaarutils.features.ItemModifiers;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.PlayerActionUtil;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import lombok.Getter;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;
import tech.thatgravyboat.skyblockapi.api.item.VisualItemAccessorKt;

import java.util.List;
import java.util.Optional;

public abstract class RestrictionHelper<T extends RestrictionHelper.RestrictionState> extends BUListener implements LoreModifier, AbstractItemModifier {
    public interface RestrictionState {
        @NotNull
        ItemInfo targetItem();
        @NotNull
        List<RestrictionControl<?>> triggeredRestrictors();
    }

    @Getter
    protected String name;

    protected abstract int getClicksOverride();
    protected abstract String getMessagePrefix();
    protected abstract List<RestrictionControl<?>> getRestrictors();

    @Getter
    private transient int clicks = 0;
    private transient boolean isRestricted = true;
    private transient Optional<T> state = Optional.empty();

    protected abstract Optional<T> makeState(@NotNull ContainerLoadedEvent event);

    protected void resetState() {
        state = Optional.empty();
    }

    public RestrictionHelper(@NotNull String name) {
        super();
        this.name = name;
    }

    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    public void onScreenInitialized(@NotNull ScreenInitializedEvent event) {
        clicks = 0;
        isRestricted = true;
        state = Optional.empty();
    }

    // Subscribes to the local SlotInteractionEvent rather than SkyblockAPI's mouse-only
    // SlotClickEvent so keyboard-driven interactions (hotbar number keys, drop key, ...) are also
    // gated — the whole point of the restriction is to prevent accidental irreversible sells.
    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    public void onSlotClicked(@NotNull SlotInteractionEvent event) {
        // ItemInfo.slotIndex() is a container index (see SellablePageLayout#getSlot), so it is
        // correct to compare against getContainerSlot(); but player-inventory slots share that
        // index space (0-35) and would trip the restriction on unrelated clicks. Exclude them.
        boolean isRestrictedSlot = !event.isInPlayerInventory() && state.map(RestrictionState::targetItem)
                .map(info -> info.slotIndex() == event.getSlot().getContainerSlot())
                .orElse(false);

        if (!isRestrictedSlot) return;

        if (isRestricted && clicks < getClicksOverride()) {
            clicks++;

            // Refresh the "Safety clicks remaining" lore now that the count changed.
            retriggerModifier();
            PlayerActionUtil.notifyAll(getMessage(state.get()));

            event.cancel();
            return;
        }

        Util.logMessage("%s: override threshold reached (%d) — action proceeding".formatted(name, getClicksOverride()));
    }

    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    public void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        state = makeState(event);
        isRestricted = state.map(state -> !state.triggeredRestrictors().isEmpty()).orElse(true);
        clicks = 0;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return false;

        return slot != null && state
                .map(RestrictionState::targetItem)
                .map(info -> info.slotIndex() == slot.getContainerSlot())
                .orElse(false);
    }

    @Override
    public boolean appliesTo(ItemStack stack) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return false;

        return state.map(RestrictionState::targetItem)
                .map(info -> {
                    var context = ScreenManager.getInstance().currentOrNull();
                    if (context == null) return false;

                    var screen = context.as(AbstractContainerScreen.class);
                    if (screen.isEmpty()) return false;

                    for (Slot slot : screen.get().getMenu().slots) {
                        if (slot.getContainerSlot() != info.slotIndex()) continue;

                        ItemStack original = slot.getItem();
                        ItemStack visual = VisualItemAccessorKt.getVisualItem(original);

                        if (original == stack || (visual != null && visual == stack)) return true;
                    }

                    return false;
                })
                .orElse(false);
    }

    @Override
    public ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.AT_MODIFICATION;
    }

    @Override
    public Result modifyLore(ItemStack stack, List<Component> lore, @Nullable Result previous, @Nullable ScreenContext context) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            merger.copy(); // item name

            merger.add(withAtModificationIndicator(
                    Component.literal("Safety clicks remaining: " + remaining)
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.YELLOW)
                                    .withItalic(false)
                                    .withBold(false))));
            merger.add(Component.literal(""));

            return Result.HANDLED;
        });
    }

    @Override
    public Optional<DataComponentPatch> patchComponents(ItemStack stack, @Nullable Slot slot) {
        int remaining = getClicksOverride() - getClicks();

        if (!isRestricted || remaining <= 0) return Optional.empty();

        return Optional.of(DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, String.valueOf(remaining))
                .build());
    }

    protected @NotNull List<RestrictionControl<?>> collectOtherItemsTriggered(@NotNull SellableItemList.OtherItems otherItems) {
        return getRestrictors().stream()
                .filter(control -> control instanceof DoubleRestrictionControl doubleControl && switch (doubleControl.getRule()) {
                    case PRICE -> otherItems.totalValue() > doubleControl.getAmount();
                    case VOLUME -> otherItems.volume() > doubleControl.getAmount();
                })
                .toList();
    }

    protected @NotNull String getMessage(@NotNull T state) {
        StringBuilder message = new StringBuilder(getMessagePrefix());

        for (RestrictionControl<?> control : state.triggeredRestrictors()) {
            message.append(" ").append(control.describeRule());
        }

        message.append(" (Safety Clicks Left: ").append(getClicksOverride() - getClicks()).append(")");
        return message.toString();
    }

    private void retriggerModifier() {
        state.map(RestrictionState::targetItem)
                .ifPresent(info -> {
                    var context = ScreenManager.getInstance().currentOrNull();
                    if (context == null) return;

                    var screen = context.as(AbstractContainerScreen.class);
                    if (screen.isEmpty()) return;

                    screen.get().getMenu().slots.stream()
                            .filter(slot -> slot.getContainerSlot() == info.slotIndex())
                            .findFirst()
                            .ifPresent(slot -> {
                                ItemModifiers.clear(slot.getItem());
                                ItemModifiers.tryModify(slot.getItem(), ModifierSource.CONTAINER, context, slot);
                            });
                });
    }
}