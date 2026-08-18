package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.InstantSellParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellSacksParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.SellablePageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.google.common.collect.MapMaker;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerInventoryChangeEvent;
import tech.thatgravyboat.skyblockapi.api.profile.items.sacks.SacksAPI;

import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * Maintains the current Bazaar screen's player-sellable data across three namespaces:
 *
 * <ul>
 *   <li>{@link InstantSell} — parsed Instant Sell orders for the context.</li>
 *   <li>{@link SellSacks} — parsed Sell Sacks orders for the context.</li>
 *   <li>{@link Targets} — the player's held stacks which would be sold by an Instant Sell.</li>
 * </ul>
 *
 * <p>{@code SellSacks} is imprecise as players can hold well over 1,300 products in their sacks,
 * and thus for any sellable context (a scoped catalog page or the direct Bazaar overview),
 * most items will be folded into {@link SellableItemList.OtherItems}.
 *
 * <p>This is a limitation per the lack of a proper {@code BazaarScreenType} → {@code CATALOGS}
 * reference to index via {@link SacksAPI}, because Hypixel doesn't offer a proper endpoint of
 * the Bazaar Catalogs/Products.
 */
@Module
public final class SellableAPI extends BUListener implements ScreenConstrained {
    private record SellDataState(
            @Nullable SellableItemList instantSell,
            @Nullable SellableItemList sellSacks,
            @NotNull Map<ItemStack, TransactionType> targets
    ) {
        static @NotNull Map<ItemStack, TransactionType> newTargetsMap() {
            return new MapMaker().weakKeys().concurrencyLevel(1).makeMap();
        }

        static @NotNull SellDataState empty() {
            return new SellDataState(null, null, newTargetsMap());
        }
    }

    private static final AtomicReference<SellDataState> STATE = new AtomicReference<>(SellDataState.empty());

    public static final class InstantSell {
        private InstantSell() {}

        public static boolean hasResult() {
            return STATE.get().instantSell() != null;
        }

        public static @NotNull List<OrderInfo> orders() {
            var cache = STATE.get().instantSell();

            return cache != null ? cache.items() : List.of();
        }

        public static @NotNull Optional<SellableItemList.OtherItems> otherItems() {
            var cache = STATE.get().instantSell();

            return cache != null ? cache.otherItems() : Optional.empty();
        }

        public static void parse(@NotNull ItemInfo item, @NotNull ScreenContext context, @NotNull Optional<ProfileKey> keyOpt) {
            var result = context.is(BazaarScreenType.PRODUCT_PAGE)
                    ? InstantSellParser.parseProductPageOrder(item)
                    .map(parsed -> {
                        keyOpt.ifPresent(key -> parsed.observedTax().ifPresent(
                                observed -> TaxContext.reconcileObservedTax(observed, key)));

                        return parsed.toSellableList();
                    })
                    .orElse(SellableItemList.EMPTY)
                    : InstantSellParser.parseInstantSellOrders(item);

            STATE.updateAndGet(data -> new SellDataState(result, data.sellSacks(), SellDataState.newTargetsMap()));
        }
    }

    public static final class SellSacks {
        private SellSacks() {}

        public static boolean hasResult() {
            return STATE.get().sellSacks() != null;
        }

        public static @NotNull List<OrderInfo> orders() {
            var cache = STATE.get().sellSacks();

            return cache != null ? cache.items() : List.of();
        }

        public static @NotNull Optional<SellableItemList.OtherItems> otherItems() {
            var cache = STATE.get().sellSacks();

            return cache != null ? cache.otherItems() : Optional.empty();
        }

        public static void parse(@NotNull ItemInfo item) {
            var result = SellSacksParser.parseSackOrders(item);

            STATE.updateAndGet(data -> new SellDataState(data.instantSell(), result, data.targets()));
        }
    }

    public static final class Targets {
        private Targets() {}

        static void stamp(@NotNull ItemStack stack, @NotNull TransactionType type) {
            STATE.get().targets().put(stack, type);
        }

        public static @NotNull Optional<TransactionType> get(@NotNull ItemStack stack) {
            return Optional.ofNullable(STATE.get().targets().get(stack));
        }

        public static boolean containsKey(@NotNull ItemStack stack) {
            return STATE.get().targets().containsKey(stack);
        }

        public static void parse(@NotNull ContainerLoadedEvent event, @NotNull List<OrderInfo> orders, @NotNull TransactionType type) {
            if (orders.isEmpty()) return;

            Minecraft client = Minecraft.getInstance();
            if (client.player == null) return;

            Set<String> productIds = orders.stream()
                    .map(OrderInfo::getProductId)
                    .collect(Collectors.toSet());

            for (Slot slot : event.getPlayerSlots()) {
                var item = slot.getItem();

                if (slot.container != client.player.getInventory()) continue;

                ProductInfo.fromItemStack(item)
                        .filter(p -> productIds.contains(p.getProductId()))
                        .ifPresent(p -> stamp(item, type));
            }
        }

        public static void parseOtherItems(@NotNull ContainerLoadedEvent event, int volumeBound, @NotNull TransactionType type) {
            Minecraft client = Minecraft.getInstance();
            if (client.player == null) return;

            int remaining = volumeBound;

            for (Slot slot : event.getPlayerSlots()) {
                var item = slot.getItem();

                if (remaining <= 0) break;
                if (slot.container != client.player.getInventory()) continue;
                if (Targets.containsKey(item)) continue;

                Optional<ProductInfo> productInfo = ProductInfo.fromItemStack(item);
                if (productInfo.isEmpty()) continue;
                if (!hasActiveBuyOrders(productInfo.get())) continue;

                stamp(item, type);
                remaining -= item.getCount();
            }
        }

        private static boolean hasActiveBuyOrders(@NotNull ProductInfo productInfo) {
            OptionalDouble topPrice = PriceInfo.marketPrice(productInfo.getProductId(), TransactionType.BUY_ORDER);
            if (topPrice.isEmpty() || topPrice.getAsDouble() == 0.0) return false;

            OptionalInt orderCount = PriceInfo.orderCount(productInfo.getProductId(), TransactionType.BUY_ORDER, topPrice.getAsDouble());
            return orderCount.isPresent() && orderCount.getAsInt() > 0;
        }
    }

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(
            BazaarScreenType.MAIN_PAGE,
            BazaarScreenType.SEARCH_PAGE,
            BazaarScreenType.PRODUCTS_CATALOG_PAGE,
            BazaarScreenType.PRODUCT_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onContainerLoaded(@NotNull ContainerLoadedEvent event) {
        var keyOpt = ProfileKey.current();
        var context = event.asContext();

        SellablePageLayout.getInstantSellItem(context).ifPresent(info -> {
            InstantSell.parse(info, context, keyOpt);
            Targets.parse(event, InstantSell.orders(), TransactionType.INSTANT_SELL);

            if (context.is(BazaarScreenType.MAIN_PAGE) || context.is(BazaarScreenType.SEARCH_PAGE)) {
                InstantSell.otherItems().ifPresent(other -> Targets.parseOtherItems(event, other.volume(), TransactionType.INSTANT_SELL));
            }
        });

        SellablePageLayout.getSellSacksItem(context).ifPresent(SellSacks::parse);
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onInventoryChange(@NotNull PlayerInventoryChangeEvent event) {
        if (!InstantSell.hasResult()) return;

        ItemStack item = event.getItem();
        if (Targets.containsKey(item)) return;

        ProductInfo product = ProductInfo.fromItemStack(item).orElse(null);
        if (product == null) return;

        if (InstantSell.orders().stream().anyMatch(order -> order.getProductId().equals(product.getProductId()))) {
            Targets.stamp(item, TransactionType.INSTANT_SELL);
            return;
        }

        if (InstantSell.otherItems().isPresent()) {
            var current = ScreenManager.getInstance().currentOrNull();
            if (current != null && (current.is(BazaarScreenType.MAIN_PAGE) || current.is(BazaarScreenType.SEARCH_PAGE))) {
                if (Targets.hasActiveBuyOrders(product)) {
                    Targets.stamp(item, TransactionType.INSTANT_SELL);
                }
            }
        }
    }

    @Subscription
    private void onScreenChange(@NotNull ScreenChangeEvent.Post ignored) {
        clearAll();
    }

    private void clearAll() {
        STATE.set(SellDataState.empty());
    }
}