package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.price;

import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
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
public class BuyOrderPriceHelper extends SignInputHelper.TransactionCost implements ListEntryInfoProvider {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.BUY_ORDER_PRICE);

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
    @ContainerSlot(rows = 4, cols = 9, provider = "bazaar:buy_order_price")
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
                    The strategy with which to calculate the price to bid per item

                    COMPETITIVE: The bid will be +0.1 the current best offer on the market
                    MATCHED: The bid will be equal to that of the current best offer on the market
                    OUTBID: The bid will be -0.1 the current best offer on the market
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
                When you're already the highest bidder, stepping above yourself gains you nothing in the queue and only costs more coins.
                Leave this off and the helper holds steady when you're already ahead. Enable it if you want it to always bid competitively, even against your own orders.
                """,
            translation = "bazaarutils.config.buttons.helpers.entry.self_outbid.hint"
    )
    @ShowIf(SignInputHelper.TransactionCost.WhenCompetitivePosition.AndAdvancedMode.class)
    public boolean selfOutbid = false;

    public TransactionType transactionType = TransactionType.BUY_ORDER;

    public BuyOrderPriceHelper(int slotIndex, PricingPosition pricingPosition) {
        super("Buy Order Price Helper", BuyOrderLayouts.Price.INSTANCE);
        this.slotIndex = slotIndex;
        this.pricingPosition = pricingPosition;
    }

    public BuyOrderPriceHelper() {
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
        return Component.nullToEmpty("Bid " + getButtonItemStackSize(state) + " per item.");
    }

    @Override
    public Component getTitle(int index) {
        return Component.literal(switch (pricingPosition) {
            case COMPETITIVE -> "Bids +0.1 above best offer";
            case MATCHED -> "Bids equal to best offer";
            case OUTBID -> "Bids -0.1 below best offer";
        });
    }

    @Override
    public Component getDescription(int index) {
        ItemStackTemplate template = resolveTemplate();

        return Component.literal("Slot " + slotIndex + " · " + Util.stripFormatCodes(ItemsRepo.displayName(template).getString()));
    }

    private static int getNextSlotIndex() {
        return IntStream.rangeClosed(0, 35)
                .filter(slotIndex -> !SlotProviders.isLocked(SlotProviders.get("bazaar:buy_order_price").getTemplate(slotIndex)))
                .findFirst()
                .orElse(35);
    }
}
