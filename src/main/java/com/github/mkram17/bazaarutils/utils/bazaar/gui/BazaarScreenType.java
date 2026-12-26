package com.github.mkram17.bazaarutils.utils.bazaar.gui;

import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.InstantLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.OrderOptionsLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.screens.ProductLayouts;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.layout.ScreenLayout;
import lombok.Getter;
import net.minecraft.client.gui.screens.Screen;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.location.LocationAPI;

import java.util.Optional;
import java.util.function.Predicate;

public enum BazaarScreenType implements ScreenType {

    // ── Eager structural placeholders ─────────────────

    /**
     * All screens carrying Hypixel's " ➜ " breadcrumb: main page, search,
     * category pages, product pages. PRODUCTS_CATALOG_PAGE and PRODUCT_PAGE
     * are structurally indistinguishable at AFTER_INIT; slot content in
     * ContainerLoadedEvent discriminates them. MAIN_PAGE and SEARCH_PAGE
     * resolve immediately to concrete types but declare this page for group
     * membership.
     */
    CATALOG(true, ScreenType.named("CATALOG",
            ScreenType.isContainer()
                    .and(ScreenType.hasTitle(" ➜ ", "➜ Inst").or(ScreenType.isTruncatedTitle()))
                    .and(inBazaarFlow())
            )
    ),

    /**
     * Both INSTANT_BUY and INSTANT_SELL share the "➜ Inst" prefix.
     * The action slot (INPUT_CUSTOM_AMOUNT vs SELL_INVENTORY) discriminates.
     */
    INSTANT_TRANSACTION(true, ScreenType.named("INSTANT_TRANSACTION",
            ScreenType.isContainer()
                    .and(ScreenType.hasTitle("➜ Inst").or(ScreenType.isTruncatedTitle()))
                    .and(inBazaarFlow())
            )
    ),

    /**
     * "Order options" — slots discriminate PENDING_BUY_ORDER_OPTIONS,
     * COMPLETED_BUY_ORDER_OPTIONS, and SELL_OFFER_OPTIONS.
     */
    ORDER_OPTIONS(true, ScreenType.named("ORDER_OPTIONS",
            ScreenType.isContainer()
                    .and(ScreenType.hasTitle("Order options"))
            )
    ),

    /**
     * "Confirm" is generic in isolation. Navigation history anchors it:
     * this screen only follows a CATALOG-family screen.
     */
    INSTANT_SELL_PRODUCT_CONFIRMATION_PAGE(true, ScreenType.named("INSTANT_SELL_PRODUCT_CONFIRMATION_PAGE",
            ScreenType.isContainer()
                    .and(ScreenType.hasTitle("Confirm"))
                    .and(ScreenType.hasPreviousScreen(CATALOG).or(ScreenType.hasPreviousScreen(INSTANT_TRANSACTION)))
            )
    ),

    /**
     * "Are you sure?" is similarly generic. Only ever follows a CATALOG-family
     * screen (main page, any catalog level).
     */
    INSTANT_SELL_CATALOG_CONFIRMATION_PAGE(true, ScreenType.named("INSTANT_SELL_CATALOG_CONFIRMATION_PAGE",
            ScreenType.isContainer()
                    .and(ScreenType.hasTitle("Are you sure?"))
                    .and(ScreenType.hasPreviousScreen(CATALOG))
            )
    ),

    // ── Bazaar root ──────────────────────────────────────────────────────────────

    SEARCH_ITEM_INPUT(
            ScreenType.named("SEARCH_ITEM_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(3, "Enter query"))
    ),

    MAIN_PAGE(
            BazaarScreenType.CATALOG,
            ScreenType.named("MAIN_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Bazaar ➜ ", "➜ \"", "➜ Settings"))
    ),

    SEARCH_PAGE(
            BazaarScreenType.CATALOG,
            ScreenType.named("SEARCH_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Bazaar ➜ \""))
    ),

    SETTINGS_PAGE(
            ScreenType.named("SETTINGS_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Bazaar ➜ Settings"))
    ),

    INSTASELL_IGNORE_LIST(
            ScreenType.named("INSTASELL_IGNORE_LIST", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Instasell Ignore List"))
    ),

    // ── Instant transactions confirmations ──────────────────────────────────────────────────────

    INSTANT_SELL_PRODUCT_CONFIRMATION(
            BazaarScreenType.INSTANT_SELL_PRODUCT_CONFIRMATION_PAGE,
            ScreenType.named("INSTANT_SELL_PRODUCT_CONFIRMATION", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Confirm"))
                    .and(ScreenType.hasSlot(InstantLayouts.SellProductConfirm.CONFIRM))
    ),

    INSTANT_SELL_CATALOG_CONFIRMATION(
            BazaarScreenType.INSTANT_SELL_CATALOG_CONFIRMATION_PAGE,
            ScreenType.named("INSTANT_SELL_CATALOG_CONFIRMATION", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Are you sure?"))
                    .and(ScreenType.hasSlot(InstantLayouts.SellCatalogConfirm.CONFIRM))
    ),

    // ── Catalog & product navigation ─────────────────────────────────────────────

    PRODUCTS_CATALOG_PAGE(
            BazaarScreenType.CATALOG,
            ScreenType.named("PRODUCTS_CATALOG_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle(" ➜ "))
                    .and(ScreenType.hasSlot(ProductLayouts.Catalog.SWITCH_VIEW_MODE))
    ),

    PRODUCT_PAGE(
            BazaarScreenType.CATALOG,
            ScreenType.named("PRODUCT_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle(" ➜ ").or(ScreenType.isTruncatedTitle()))
                    .and(ScreenType.hasSlot(ProductLayouts.Page.VIEW_GRAPHS))
    ),

    PRODUCT_GRAPHS_PAGE(
            BazaarScreenType.CATALOG,
            ScreenType.named("PRODUCT_GRAPHS_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle(" ➜ Grap").or(ScreenType.isTruncatedTitle()))
                    .and(ScreenType.hasSlot(ProductLayouts.Graphs.INSTANT_SELL_MOVING_COINS))
    ),

    INSTANT_BUY(
            BazaarScreenType.INSTANT_TRANSACTION,
            ScreenType.named("INSTANT_BUY", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("➜ Inst").or(ScreenType.isTruncatedTitle()))
                    .and(ScreenType.hasSlot(InstantLayouts.Buy.CUSTOM_AMOUNT))
    ),
    INSTANT_BUY_CUSTOM_AMOUNT_INPUT(
            ScreenType.named("INSTANT_BUY_CUSTOM_AMOUNT_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(2, "Enter amount"))
                    .and(ScreenType.hasSignLine(3, "to order"))
                    .and(ScreenType.hasPreviousScreen(INSTANT_BUY))
    ),

    INSTANT_SELL(
            BazaarScreenType.INSTANT_TRANSACTION,
            ScreenType.named("INSTANT_SELL", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("➜ Inst").or(ScreenType.isTruncatedTitle()))
                    .and(ScreenType.hasSlot(InstantLayouts.Sell.SELL_WHOLE_INVENTORY))
    ),

    // ── Buy order flow ────────────────────────────────────────────────────────────

    BUY_ORDER_AMOUNT(
            ScreenType.named("BUY_ORDER_AMOUNT", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("How many do you want?"))
    ),
    BUY_ORDER_CUSTOM_AMOUNT_INPUT(
            ScreenType.named("BUY_ORDER_CUSTOM_AMOUNT_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(2, "Enter amount"))
                    .and(ScreenType.hasSignLine(3, "to order"))
                    .and(ScreenType.hasPreviousScreen(BUY_ORDER_AMOUNT))
    ),

    BUY_ORDER_PRICE(
            ScreenType.named("BUY_ORDER_PRICE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("How much do you want to pay?"))
    ),
    BUY_ORDER_CUSTOM_PRICE_INPUT(
            ScreenType.named("BUY_ORDER_CUSTOM_PRICE_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(2, "Enter price"))
                    .and(ScreenType.hasSignLine(3, "big nerd"))
    ),

    BUY_ORDER_CONFIRMATION(
            ScreenType.named("BUY_ORDER_CONFIRMATION", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Confirm Buy Order"))
    ),

    // ── Sell offer flow ───────────────────────────────────────────────────────────

    SELL_OFFER_AMOUNT(
            ScreenType.named("SELL_OFFER_AMOUNT", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("How many are you selling?"))
    ),
    SELL_OFFER_CUSTOM_AMOUNT_INPUT(
            ScreenType.named("SELL_OFFER_CUSTOM_AMOUNT_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(2, "Enter amount"))
                    .and(ScreenType.hasSignLine(3, "to sell"))
    ),

    SELL_OFFER_PRICE(
            ScreenType.named("SELL_OFFER_PRICE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("At what price are you selling?"))
    ),
    SELL_OFFER_CUSTOM_PRICE_INPUT(
            ScreenType.named("SELL_OFFER_CUSTOM_PRICE_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(2, "Enter price"))
                    .and(ScreenType.hasSignLine(3, "per unit"))
    ),

    SELL_OFFER_CONFIRMATION(
            ScreenType.named("SELL_OFFER_CONFIRMATION", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Confirm Sell Offer"))
    ),

    // ── Order management ──────────────────────────────────────────────────────────

    ORDERS_PAGE(
            ScreenType.named("ORDERS_PAGE", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Bazaar Orders"))
    ),

    SELL_OFFER_OPTIONS(
            BazaarScreenType.ORDER_OPTIONS,
            ScreenType.named("SELL_OFFER_OPTIONS", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Order options"))
                    .and(ScreenType.hasSlot(OrderOptionsLayouts.SellOffer.CANCEL))
    ),

    PENDING_BUY_ORDER_OPTIONS(
            BazaarScreenType.ORDER_OPTIONS,
            ScreenType.named("PENDING_BUY_ORDER_OPTIONS", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Order options"))
                    .and(ScreenType.hasSlot(OrderOptionsLayouts.PendingBuyOrder.FLIP))
                    .and(ScreenType.hasSlot(OrderOptionsLayouts.PendingBuyOrder.CANCEL))
    ),

    COMPLETED_BUY_ORDER_OPTIONS(
            BazaarScreenType.ORDER_OPTIONS,
            ScreenType.named("COMPLETED_BUY_ORDER_OPTIONS", ScreenType.isContainer())
                    .and(ScreenType.hasTitle("Order options"))
                    .and(ScreenType.hasSlot(OrderOptionsLayouts.CompletedBuyOrder.FLIP))
                    .and(ScreenType.hasSlot(OrderOptionsLayouts.CompletedBuyOrder.CANCEL))
    ),
    COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT(
            ScreenType.named("COMPLETED_BUY_ORDER_FLIP_PRICE_INPUT", ScreenType.isSign())
                    .and(ScreenType.hasSignLine(1, "^^Flipping^^"))
                    .and(ScreenType.hasSignLine(2, "Previous price:"))
    );

    @Getter private final boolean eager;
    @Nullable @Getter private final BazaarScreenType page;
    private final ScreenType delegate;

    BazaarScreenType(boolean eager, @NotNull ScreenType delegate) {
        this.eager = eager;
        this.page = null;
        this.delegate = delegate;
    }

    BazaarScreenType(@NotNull ScreenType delegate) {
        this.eager = false;
        this.page = null;
        this.delegate = delegate;
    }

    BazaarScreenType(@NotNull BazaarScreenType page, @NotNull ScreenType delegate) {
        this.eager = false;
        this.page = page;
        this.delegate = delegate;
    }

    @Override
    public boolean test(Screen screen) {
        if (!LocationAPI.INSTANCE.isOnSkyBlock()) return false;

        return delegate.test(screen);
    }

    @Override
    public boolean includes(ScreenType other) {
        // Non-eager types cover only themselves — standard identity.
        if (!eager) return this == other;

        // Eager types cover themselves and any concrete type whose page points here.
        if (other == this) return true;

        return other instanceof BazaarScreenType bst && bst.getPage() == this;
    }

    public @NotNull Optional<ScreenLayout<BazaarScreenType>> layout() {
        return BazaarLayouts.forScreen(this);
    }

    public static void registerAll() {
        for (BazaarScreenType type : values()) {
            ScreenManager.register(type);
        }
    }

    private static @NotNull Predicate<Screen> inBazaarFlow() {
        return screen -> ScreenManager.getInstance().current()
                .flatMap(ScreenContext::type)
                .map(it -> it instanceof BazaarScreenType)
                .orElse(false);
    }
}
