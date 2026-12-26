package com.github.mkram17.bazaarutils.features.gui.inventory;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.data.SellableAPI;
import com.github.mkram17.bazaarutils.utils.annotations.modules.ItemModifier;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.SlotHighlight;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.EnumSet;
import java.util.Optional;

@ItemModifier
public class InstantSellHighlight implements SlotHighlight {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(SellableLayout.class);
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR);

    public InstantSellHighlight() {
        super();
    }

    @Override
    public boolean isEnabled() {
        return InventoryConfig.INSTANT_SELL_HIGHLIGHT_TOGGLE;
    }

    @Override
    public HighlightStyle getHighlightStyle() {
        return InventoryConfig.INSTANT_SELL_HIGHLIGHT_STYLE;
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
    public Optional<Integer> highlightColor(ItemStack stack, @Nullable Slot slot) {
        return Optional.of(InventoryConfig.INSTANT_SELL_HIGHLIGHT_COLOR);
    }
}
