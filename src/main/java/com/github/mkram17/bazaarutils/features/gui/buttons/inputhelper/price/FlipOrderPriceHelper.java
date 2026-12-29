package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price;

import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemRef;
import com.github.mkram17.bazaarutils.utils.minecraft.item.ItemsRepo;

import com.teamresourceful.resourcefulconfig.api.annotations.Comment;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigEntry;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigObject;
import com.teamresourceful.resourcefulconfig.api.annotations.ConfigOption;
import com.teamresourceful.resourcefulconfig.api.types.info.ListEntryInfoProvider;
import lombok.Getter;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStackTemplate;
import org.jspecify.annotations.NullMarked;

import java.util.stream.IntStream;

@NullMarked
@Getter
@ConfigObject
public class FlipOrderPriceHelper extends SignInputHelper.TransactionFlip implements ListEntryInfoProvider {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.COMPLETED_BUY_ORDER_OPTIONS);

    @ConfigEntry(
            id = "item_id",
            translation = "bazaarutils.config.schema.container_button.item_id.label"
    )
    @Comment(
            value = "The item that will be placed as the button.",
            translation = "bazaarutils.config.schema.container_button.item_id.hint"
    )
    @ConfigOption.Renderer("bazaarutils:item")
    @ShowIf(AdvancedConfigurationMode.class)
    public String itemId = "minecraft:green_stained_glass_pane";

    @ConfigEntry(
            id = "slot_index",
            translation = "bazaarutils.config.schema.container_button.slot_index.label"
    )
    @Comment(
            value = "The container slot where the button will be registered at",
            translation = "bazaarutils.config.schema.container_button.slot_index.hint"
    )
    @ContainerSlot(rows = 4, cols = 9, provider = "bazaar:flip_filled_buy_order")
    @ConfigOption.Range(min = 0, max = 35)
    @ConfigOption.Renderer("bazaarutils:slot")
    @ShowIf(AdvancedConfigurationMode.class)
    public int slotIndex;

    @ConfigEntry(
            id = "pricing_position",
            translation = "bazaarutils.config.buttons.helpers.entry.pricing_position.label"
    )
    @Comment(
            value = """
                    The strategy with which to calculate the ask price per item

                    COMPETITIVE: The ask will be -0.1 below the current best sell offer on the market
                    MATCHED: The ask will be equal to the current best sell offer on the market
                    OUTBID: The ask will be +0.1 above the current best sell offer on the market
                    """,
            translation = "bazaarutils.config.buttons.helpers.entry.pricing_position.hint"
    )
    @ConfigOption.SearchTerm({"price", "pricing", "position", "competitive", "matched", "outbid"})
    public PricingPosition pricingPosition;

    @ConfigEntry(
            id = "empty_market_price",
            translation = "bazaarutils.config.buttons.helpers.entry.empty_market_price.label"
    )
    @Comment(
            value = """
                    When the order book is completely empty, the helper has no price to reference.
                    Set this to a value you'd be comfortable starting from — it gets treated
                    the same way a live market price would, with your position strategy applied on top.
                    """,
            translation = "bazaarutils.config.buttons.helpers.entry.empty_market_price.hint"
    )
    @ConfigOption.Range(min = 0.1, max = 1_000_000_000.0)
    @ShowIf(AdvancedConfigurationMode.class)
    public double emptyMarketPrice = PriceInfo.MINIMUM_PRICE;

    @ConfigEntry(
            id = "self_outbid",
            translation = "bazaarutils.config.buttons.helpers.entry.self_outbid.label"
    )
    @Comment(
            value = """
                When you're already the lowest seller, stepping below yourself gains you nothing in the queue and only loses coins.
                Leave this off and the helper holds steady when you're already ahead. Enable it if you want it to always price competitively, even against your own offers.
                """,
            translation = "bazaarutils.config.buttons.helpers.entry.self_outbid.hint"
    )
    @ShowIf(SignInputHelper.TransactionCost.WhenCompetitivePosition.AndAdvancedMode.class)
    public boolean selfOutbid = false;

    public TransactionType transactionType = TransactionType.SELL_OFFER;

    public FlipOrderPriceHelper(int slotIndex, PricingPosition pricingPosition) {
        super("Flip Order Price Helper", OrderOptionsLayouts.CompletedBuyOrder.INSTANCE);
        this.slotIndex = slotIndex;
        this.pricingPosition = pricingPosition;
    }

    public FlipOrderPriceHelper() {
        this(getNextSlotIndex(), PricingPosition.COMPETITIVE);
    }

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Override
    public ItemRef getItemRef() {
        return ItemRef.of(this::getItemId);
    }

    @Override
    protected Component getButtonItemText(TransactionState state) {
        return Component.nullToEmpty("Ask " + getButtonItemStackSize(state) + " per item.");
    }

    @Override
    public Component getTitle(int index) {
        return Component.literal(switch (pricingPosition) {
            case COMPETITIVE -> "Flips asking -0.1 below best offer";
            case MATCHED -> "Flips asking equal to best offer";
            case OUTBID -> "Flips asking +0.1 above best offer";
        });
    }

    @Override
    public Component getDescription(int index) {
        ItemStackTemplate template = resolveTemplate();

        return Component.literal("Slot " + slotIndex + " · " + Util.stripFormatCodes(ItemsRepo.displayName(template).getString()));
    }

    private static int getNextSlotIndex() {
        return IntStream.rangeClosed(0, 35)
                .filter(slotIndex -> !SlotProviders.isLocked(SlotProviders.get("bazaar:flip_filled_buy_order").getTemplate(slotIndex)))
                .findFirst()
                .orElse(35);
    }
}
