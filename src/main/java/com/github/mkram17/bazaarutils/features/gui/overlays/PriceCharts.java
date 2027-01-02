package com.github.mkram17.bazaarutils.features.gui.overlays;

import com.github.mkram17.bazaarutils.config.features.gui.InventoryConfig;
import com.github.mkram17.bazaarutils.core.Result;
import com.github.mkram17.bazaarutils.data.bazaar.conversions.BazaarConversions;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerActionEvent;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.debug.ErrorSource;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerAction;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.SlotZone;
import com.github.mkram17.bazaarutils.utils.minecraft.item.StackStateCache;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.AbstractItemModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.LoreModifier;
import com.github.mkram17.bazaarutils.utils.minecraft.item.modifier.ModifyIndicator;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

@NullMarked
@AbstractItemModifier.Modifier
public class PriceCharts implements LoreModifier {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(PriceCharts.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.any();
    private static final EnumSet<SlotZone> SLOT_ZONES = EnumSet.of(
            SlotZone.TOP_CONTAINER, SlotZone.PLAYER_MAIN, SlotZone.PLAYER_HOTBAR, SlotZone.PLAYER_OFFHAND);

    private final StackStateCache<ProductInfo> productCache = StackStateCache.of(BazaarConversions.generation());

    @Override
    public boolean isEnabled() {
        return InventoryConfig.PRICE_CHARTS_TOGGLE;
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    public boolean appliesToScreen(@Nullable ScreenContext context) {
        return InventoryConfig.PRICE_CHARTS_SHOW_OUTSIDE_BAZAAR || LoreModifier.super.appliesToScreen(context);
    }

    @Override
    public ModifyIndicator.IndicatorPlacement indicatorPlacement() {
        return ModifyIndicator.IndicatorPlacement.AT_MODIFICATION;
    }

    @Override
    public EnumSet<SlotZone> getSlotZones() {
        return SLOT_ZONES;
    }

    @Override
    public boolean appliesTo(ItemStack stack, @Nullable Slot slot, @Nullable ScreenContext context) {
        return resolveProduct(stack).isPresent();
    }

    @Override
    public Result modifyLore(
            ItemStack stack,
            List<Component> lore,
            @Nullable Result previous,
            @Nullable Slot slot,
            @Nullable ScreenContext context
    ) {
        Optional<ProductInfo> product = resolveProduct(stack);
        if (product.isEmpty()) return Result.UNMODIFIED;

        return withMerger(lore, merger -> {
            copyAll(merger);

            space(merger);

            merger.add(Component.literal("CTRL+SHIFT click for price charts & other info")
                    .withStyle(style -> style
                            .withColor(ChatFormatting.GOLD)
                            .withBold(true)
                            .withItalic(false)));
            merger.add(withAtModificationIndicator(
                    Component.literal("Powered by skyblock.finance")
                            .withStyle(style -> style
                                    .withColor(ChatFormatting.GRAY)
                                    .withBold(false)
                                    .withItalic(false))));

            return Result.HANDLED;
        });
    }

    @Override
    public Result onClick(ItemStack stack, ContainerActionEvent.Pre event) {
        if (!(event.getAction() instanceof ContainerAction.Click(var ignored, boolean shift) && shift)
                || !Minecraft.getInstance().hasControlDown()) {
            return Result.UNMODIFIED;
        }

        Optional<ProductInfo> productInfo = resolveProduct(stack);
        if (productInfo.isEmpty()) return Result.UNMODIFIED;

        String link = "https://skyblock.finance/items/" + productInfo.get().getProductId();

        Minecraft.getInstance().gui.setScreen(new ConfirmLinkScreen(confirmed -> {
            if (confirmed) {
                try {
                    net.minecraft.util.Util.getPlatform().openUri(new URI(link));
                } catch (URISyntaxException ex) {
                    PlayerChat.error(
                            LOG,
                            ErrorSource.of("gui/overlays/price_charts/uri"),
                            "Failed to open skyblock.finance link (" + link + ")",
                            ex,
                            ErrorReport.create()
                                    .field("productId", productInfo.get().getProductId())
                                    .field("link", link));
                }
            }

            Minecraft.getInstance().gui.setScreen(null);
        }, link, true));

        return Result.CONSUMED;
    }

    private Optional<ProductInfo> resolveProduct(ItemStack stack) {
        return productCache.get(stack, ProductInfo::fromItemStack);
    }
}
