package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount;

import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.data.bazaar.sources.remote.ApiSnapshotDataSource;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionOptionParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.BuyOrderLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PricingPosition;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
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

import java.util.OptionalInt;
import java.util.stream.IntStream;

@NullMarked
@Getter
@ConfigObject
public class BuyOrderAmountHelper extends SignInputHelper.TransactionAmount implements ListEntryInfoProvider {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(BuyOrderAmountHelper.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.BUY_ORDER_AMOUNT);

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
            value = "The container slot where the button will be placed.",
            translation = "bazaarutils.config.schema.container_button.slot_index.hint"
    )
    @ContainerSlot(rows = 4, cols = 9, provider = "bazaar:buy_order_amount")
    @ConfigOption.Range(min = 0, max = 35)
    @ConfigOption.Renderer("bazaarutils:slot")
    @ShowIf(AdvancedConfigurationMode.class)
    public int slotIndex;

    @ConfigEntry(
            id = "amount_strategy",
            translation = "bazaarutils.config.buttons.helpers.entry.amount_strategy.label"
    )
    @Comment(
            value = """
                    The strategy with which to calculate the amount value.

                    MAX: Will order the maximum amount you may order considering the action (instant, order).
                    FIXED: Will order whatever amount you've configured below.
                    """,
            translation = "bazaarutils.config.buttons.helpers.entry.amount_strategy.hint"
    )
    @ConfigOption.SearchTerm({"amount", "strategy", "max", "fixed"})
    public AmountStrategy amountStrategy = AmountStrategy.MAX;

    @ConfigEntry(
            id = "fixed_amount",
            translation = "bazaarutils.config.buttons.helpers.entry.fixed_amount.label"
    )
    @Comment(
            value = "Amount used for FIXED input strategy.",
            translation = "bazaarutils.config.buttons.helpers.entry.fixed_amount.hint"
    )
    @ConfigOption.SearchTerm({"fixed", "amount"})
    @ShowIf(SignInputHelper.TransactionAmount.WhenFixedStrategy.class)
    public int fixedAmount = 1;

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

    public TransactionType transactionType = TransactionType.BUY_ORDER;

    public BuyOrderAmountHelper(int slotIndex) {
        super("Buy Order Amount Helper", BuyOrderLayouts.Amount.INSTANCE);
        this.slotIndex = slotIndex;
    }

    public BuyOrderAmountHelper() {
        this(getNextSlotIndex());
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
    protected int computeFixedValue(TransactionState state) {
        return getFixedAmount();
    }

    @Override
    protected OptionalInt computeMaxValue(TransactionAmount.TransactionState state) {
        var competitiveOpt = PriceInfo.priceForPosition(state.productInfo().getProductId(), getTransactionType(), PricingPosition.COMPETITIVE);

        double competitive;
        if (competitiveOpt.isPresent()) {
            competitive = competitiveOpt.getAsDouble();
        } else {
            if (!ApiSnapshotDataSource.hasAppliedSnapshot()) return OptionalInt.empty();

            competitive = Math.max(PriceInfo.MINIMUM_PRICE, emptyMarketPrice);
            LOG.debug("{}.computeMaxValue: book empty for {} — using fallback price {}", name, state.productInfo().getProductId(), competitive);
        }

        int amountCanAfford = (int) Math.min(state.purse() / competitive, 71680);

        int limit = TransactionOptionParser.findBuyOrderAmountLimit(state.inputSign().itemStack()).orElse(amountCanAfford);

        return OptionalInt.of(Math.min(amountCanAfford, limit));
    }

    @Override
    protected Component getButtonItemText(TransactionState state) {
        return Component.nullToEmpty("Order " + getButtonItemStackSize(state) + " items.");
    }

    @Override
    public Component getTitle(int index) {
        return Component.literal(switch (amountStrategy) {
            case AmountStrategy.MAX -> "Orders MAX possible items";
            case AmountStrategy.FIXED -> "Orders " + fixedAmount + " items";
        });
    }

    @Override
    public Component getDescription(int index) {
        ItemStackTemplate template = resolveTemplate();

        return Component.literal("Slot " + slotIndex + " · " + Util.stripFormatCodes(ItemsRepo.displayName(template).getString()));
    }

    private static int getNextSlotIndex() {
        return IntStream.rangeClosed(0, 35)
                .filter(slotIndex -> !SlotProviders.isLocked(SlotProviders.get("bazaar:buy_order_amount").getTemplate(slotIndex)))
                .findFirst()
                .orElse(35);
    }
}
