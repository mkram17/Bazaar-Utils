package com.github.mkram17.bazaarutils.features.gui.inventory.highlights;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.utils.bazaar.RestrictionHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.DebuggableItemModifier;

import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.List;
import java.util.OptionalInt;

@NullMarked
@AbstractItemModifier.Modifier
public class InstantSellHighlight implements SlotHighlight, DebuggableItemModifier {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(SellableLayout.class);
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR);

    @Override
    public boolean isEnabled() {
        return InventoryConfig.Highlights.INSTANT_SELL_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.Highlights.INSTANT_SELL_HIGHLIGHT_STYLE;
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    public EnumSet<SlotZone> getSlotZones() {
        return SLOT_ZONES;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return SellableAPI.Targets.get(stack)
                .map(target -> target.isInstant() && target.isSell())
                .orElse(false);
    }

    @Override
    public OptionalInt highlightColor(ItemStack stack, @Nullable Slot slot) {
        return OptionalInt.of(InventoryConfig.Highlights.INSTANT_SELL_HIGHLIGHT_COLOR);
    }

    @Override
    public boolean isDebugEnabled() {
        return RestrictionHelper.isDebugTooltipEnabled();
    }

    @Override
    public boolean appliesToDebug(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return SellableAPI.Targets.get(stack).isPresent();
    }

    @Override
    public Result appendDebugTooltip(ItemStack stack, List<Component> tooltip, @Nullable Slot slot, @Nullable ScreenContext context) {
        TransactionType target = SellableAPI.Targets.get(stack).orElse(null);
        if (target == null) return Result.UNMODIFIED;

        boolean expanded = DebuggableItemModifier.isAltDown();
        boolean matched = target.isInstant() && target.isSell();
        String status = matched
                ? "Instant Sell Highlight: matched"
                : "Instant Sell Highlight: clear";

        tooltip.add(Component.empty());
        tooltip.add(DebuggableItemModifier.debugHeader(status, expanded));

        if (expanded) {
            tooltip.add(DebuggableItemModifier.debugLine("Target", target.toString()));
            tooltip.add(DebuggableItemModifier.debugLine("Style", getHighlightStyle().name()));
        }

        return Result.HANDLED;
    }
}
