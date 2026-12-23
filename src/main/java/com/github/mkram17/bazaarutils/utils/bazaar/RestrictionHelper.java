package com.github.mkram17.bazaarutils.utils.bazaar;

import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.events.predicates.OnlyWhenEnabled;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.DoubleRestrictionControl;
import com.github.mkram17.bazaarutils.features.gui.inventory.restrictions.controls.RestrictionControl;
import com.github.mkram17.bazaarutils.utils.GenerationKeyed;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.Result;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInputProfile;
import com.github.mkram17.bazaarutils.utils.minecraft.components.CustomDataComponents;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import lombok.Getter;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenInitializedEvent;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

public abstract class RestrictionHelper<T> extends BUListener implements LoreModifier, DebuggableItemModifier, GenerationKeyed {
    @DeveloperTool
    public static final DebugToggle DEBUG_TOOLTIP = DeveloperTools.toggle(
            "tooltips/restrictions",
            "Shows sell restriction and instant-sell target evaluation details on tooltips."
    );

    private static final EnumSet<SlotZone> TOP_CONTAINER_ONLY = EnumSet.of(SlotZone.TOP_CONTAINER);

    @Getter
    protected String name;

    @Getter
    private transient Optional<T> state = Optional.empty();

    @Getter
    private transient GenerationKeyed.Token generation = GenerationKeyed.Token.initial();

    public RestrictionHelper(@NotNull String name) {
        super();
        this.name = name;
    }

    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    public final void onScreenInitialized(@NotNull ScreenInitializedEvent event) {
        resetState();
    }

    @Subscription(inherited = true)
    @OnlyWhenEnabled
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    public final void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        state = makeState(event);
        onStateLoaded(state);
        bumpGeneration();
    }

    // Runs at LOW priority so higher-priority modifiers (such as PriceCharts) run first
    // without burning safety clicks.
    @Override
    public int getPriority() {
        return Priority.LOW;
    }

    @Override
    public final EnumSet<SlotZone> getSlotZones() {
        return TOP_CONTAINER_ONLY;
    }

    @Override
    public boolean isDebugEnabled() {
        return isDebugTooltipEnabled();
    }

    @Override
    public ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.AT_MODIFICATION;
    }

    @Override
    public final Result onClick(@NotNull ItemStack stack, @NotNull ContainerActionEvent.Pre event) {
        if (!event.getZone().isTopContainer()
                || event.isDoubleClickBurst()
                || !isActionGated(event.getAction())) {
            return Result.UNMODIFIED;
        }

        return handleSlotClicked(event);
    }

    public static boolean isDebugTooltipEnabled() {
        return DEBUG_TOOLTIP.get();
    }

    protected abstract int getClicksOverride();

    protected abstract String getMessagePrefix();

    protected abstract List<RestrictionControl<?>> getRestrictors();

    protected abstract Optional<T> makeState(@NotNull ContainerLoadedEvent event);

    protected abstract void onStateLoaded(@NotNull Optional<T> loaded);

    protected abstract Result handleSlotClicked(@NotNull ContainerActionEvent.Pre event);

    /**
     * Returns {@code true} if {@code action} triggers the restricted Hypixel control and should
     * count against / be blocked by safety clicks. Defaults to {@link BazaarInputProfile#STANDARD_BUTTON}.
     */
    protected boolean isActionGated(@NotNull ContainerAction action) {
        return BazaarInputProfile.STANDARD_BUTTON.test(action);
    }

    protected final void bumpGeneration() {
        generation = generation.next();
    }

    protected void resetState() {
        state = Optional.empty();
        bumpGeneration();
    }

    protected @NotNull Result applySafetyClicksLore(@NotNull List<Component> lore, int remaining) {
        if (remaining <= 0) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            if (merger.canRead()) merger.copy(); // item name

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

    protected @NotNull Optional<DataComponentPatch> safetyClicksPatch(int remaining) {
        if (remaining <= 0) return Optional.empty();

        return Optional.of(DataComponentPatch.builder()
                .set(CustomDataComponents.CUSTOM_SIZE, String.valueOf(remaining))
                .build());
    }

    protected @NotNull Result appendRestrictionDebugTooltip(
            @NotNull List<Component> tooltip,
            boolean restricted,
            int clicks,
            @Nullable List<RestrictionControl<?>> triggeredRestrictors) {
        int threshold = getClicksOverride();
        boolean blocked = restricted && clicks < threshold;
        boolean overridden = restricted && clicks >= threshold;

        String status = blocked
                ? name + ": blocking (" + clicks + "/" + threshold + ")"
                : overridden
                ? name + ": overridden (" + clicks + "/" + threshold + ")"
                : name + ": clear";

        boolean expanded = DebuggableItemModifier.isAltDown();

        tooltip.add(Component.empty());
        tooltip.add(DebuggableItemModifier.debugHeader(status, expanded));

        if (expanded && triggeredRestrictors != null) {
            if (triggeredRestrictors.isEmpty()) {
                tooltip.add(DebuggableItemModifier.debugLine("Rules", "none"));
            } else {
                for (RestrictionControl<?> control : triggeredRestrictors) {
                    tooltip.add(DebuggableItemModifier.debugLine("Rule", control.describeRule()));
                }
            }
        }

        return Result.HANDLED;
    }

    protected @NotNull String formatMessage(@NotNull List<RestrictionControl<?>> triggeredRestrictors, int remaining) {
        StringBuilder message = new StringBuilder(getMessagePrefix());

        for (RestrictionControl<?> control : triggeredRestrictors) {
            message.append(" ").append(control.describeRule());
        }

        message.append(" (Safety Clicks Left: ").append(remaining).append(")");
        return message.toString();
    }

    protected @NotNull List<RestrictionControl<?>> collectOtherItemsTriggered(@NotNull SellableItemList.OtherItems otherItems) {
        return getRestrictors().stream()
                .filter(control -> control instanceof DoubleRestrictionControl doubleControl && switch (doubleControl.getRule()) {
                    case PRICE -> otherItems.totalValue() > doubleControl.getAmount();
                    case VOLUME -> otherItems.volume() > doubleControl.getAmount();
                })
                .toList();
    }
}
