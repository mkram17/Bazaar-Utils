package com.github.mkram17.bazaarutils.features.gui.buttons.inputhelper.amount;

import com.github.mkram17.bazaarutils.config.util.api.SlotProviders;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ContainerSlot;
import com.github.mkram17.bazaarutils.config.util.api.annotations.ShowIf;
import com.github.mkram17.bazaarutils.config.util.api.conditions.AdvancedConfigurationMode;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.SignInputHelper;
import com.github.mkram17.bazaarutils.utils.bazaar.components.TransactionOptionParser;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarInventoryLookup;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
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
public class InstantBuyAmountHelper extends SignInputHelper.TransactionAmount implements ListEntryInfoProvider {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.INSTANT_BUY);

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
    @ContainerSlot(rows = 4, cols = 9, provider = "bazaar:instant_buy_amount")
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

    public TransactionType transactionType = TransactionType.INSTANT_BUY;

    public InstantBuyAmountHelper(int slotIndex) {
        super("Instant Buy Amount Helper", InstantLayouts.Buy.INSTANCE);
        this.slotIndex = slotIndex;
    }

    public InstantBuyAmountHelper() {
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
        ItemInfo sign = InstantLayouts.Buy.INSTANCE.resolve(state.context(), InstantLayouts.Buy.FILL_INVENTORY_SIGN).orElse(null);
        if (sign != null) {
            var optionAmount = TransactionOptionParser.findOptionAmount(sign.itemStack());
            if (optionAmount.isPresent()) return OptionalInt.of((int) Math.floor(optionAmount.getAsDouble()));
        }

        return OptionalInt.of(BazaarInventoryLookup.remainingInventoryCapacity(
                state.playerInventory(),
                state.productItem().itemStack(),
                state.productInfo().getProductId()));
    }

    @Override
    protected Component getButtonItemText(TransactionState state) {
        return Component.nullToEmpty("Purchase " + getButtonItemStackSize(state) + " items.");
    }

    @Override
    public Component getTitle(int index) {
        return Component.literal(switch (amountStrategy) {
            case MAX -> "Buys MAX possible items";
            case FIXED -> "Buys " + fixedAmount + " items";
        });
    }

    @Override
    public Component getDescription(int index) {
        ItemStackTemplate template = resolveTemplate();

        return Component.literal("Slot " + slotIndex + " · " + Util.stripFormatCodes(ItemsRepo.displayName(template).getString()));
    }

    private static int getNextSlotIndex() {
        return IntStream.rangeClosed(0, 35)
                .filter(slotIndex -> !SlotProviders.isLocked(SlotProviders.get("bazaar:instant_buy_amount").getTemplate(slotIndex)))
                .findFirst()
                .orElse(35);
    }
}
