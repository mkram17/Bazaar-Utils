package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.InstantSellParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellSacksParser;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.SellablePageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxContext;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ScreenSnapshotHistory;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.google.common.collect.MapMaker;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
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
            @Nullable TaxRate observedTax,
            Map<ItemStack, TransactionType> targets
    ) {
        static Map<ItemStack, TransactionType> newTargetsMap() {
            return new MapMaker().weakKeys().concurrencyLevel(1).makeMap();
        }

        static SellDataState empty() {
            return new SellDataState(null, null, null, newTargetsMap());
        }
    }

    public record TargetEntry(
            int slot,
            @NotNull String productId,
            @NotNull String displayName,
            int count,
            @NotNull TransactionType transactionType
    ) implements Describable {
        public static final Codec<TargetEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(TargetEntry::slot),
                Codec.STRING.fieldOf("productId").forGetter(TargetEntry::productId),
                Codec.STRING.fieldOf("displayName").forGetter(TargetEntry::displayName),
                Codec.INT.fieldOf("count").forGetter(TargetEntry::count),
                TransactionType.CODEC.fieldOf("transactionType").forGetter(TargetEntry::transactionType)
        ).apply(instance, TargetEntry::new));

        @Override
        public @NotNull String describe() {
            if (slot >= 0) {
                return "[slot %d] %s (\"%s\") x%d [%s]".formatted(slot, productId, displayName, count, transactionType);
            }
            return "%s (\"%s\") x%d [%s]".formatted(productId, displayName, count, transactionType);
        }
    }

    public record SellableSnapshot(
            @NotNull String screenId,
            @Nullable String screenType,
            @NotNull String title,
            long capturedAtMs,
            @Nullable SellableItemList instantSell,
            @Nullable SellableItemList sellSacks,
            @Nullable TaxRate observedTax,
            @NotNull List<TargetEntry> targets
    ) {
        public SellableSnapshot {
            targets = List.copyOf(targets);
        }

        public int targetCount() {
            return targets.size();
        }

        public static final Codec<SellableSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("screenId").forGetter(SellableSnapshot::screenId),
                Codec.STRING.optionalFieldOf("screenType").forGetter(snapshot -> Optional.ofNullable(snapshot.screenType())),
                Codec.STRING.fieldOf("title").forGetter(SellableSnapshot::title),
                Codec.LONG.fieldOf("capturedAtMs").forGetter(SellableSnapshot::capturedAtMs),
                SellableItemList.CODEC.optionalFieldOf("instantSell").forGetter(snapshot -> Optional.ofNullable(snapshot.instantSell())),
                SellableItemList.CODEC.optionalFieldOf("sellSacks").forGetter(snapshot -> Optional.ofNullable(snapshot.sellSacks())),
                TaxRate.CODEC.optionalFieldOf("observedTax").forGetter(snapshot -> Optional.ofNullable(snapshot.observedTax())),
                TargetEntry.CODEC.listOf().fieldOf("targets").forGetter(SellableSnapshot::targets)
        ).apply(instance, (screenId, screenType, title, capturedAtMs, instantSell, sellSacks, observedTax, targets) ->
                new SellableSnapshot(
                        screenId,
                        screenType.orElse(null),
                        title,
                        capturedAtMs,
                        instantSell.orElse(null),
                        sellSacks.orElse(null),
                        observedTax.orElse(null),
                        targets)));
    }

    private static final AtomicReference<SellDataState> STATE = new AtomicReference<>(SellDataState.empty());
    private static final ScreenSnapshotHistory<SellableSnapshot> SNAPSHOTS = new ScreenSnapshotHistory<>(
            "Bazaar Utils - Screen: Sellable",
            "No sellable snapshot found for screen id ",
            SellableSnapshot::screenId,
            SellableAPI::buildDebugDump,
            (snapshot, now) -> {
                String typeName = snapshot.screenType() != null ? snapshot.screenType() : "UNKNOWN";
                return "%s (\"%s\") · %d targets · %s".formatted(
                        typeName, snapshot.title(), snapshot.targetCount(), TimeUtil.formatAge(now, snapshot.capturedAtMs()));
            });

    private static @NotNull List<TargetEntry> captureTargets(Map<ItemStack, TransactionType> targets) {
        if (targets.isEmpty()) return List.of();

        IdentityHashMap<ItemStack, Integer> slotByStack = new IdentityHashMap<>();
        var player = Minecraft.getInstance().player;
        if (player != null) {
            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (!stack.isEmpty()) {
                    slotByStack.putIfAbsent(stack, i);
                }
            }
        }

        List<TargetEntry> captured = new ArrayList<>(targets.size());
        for (Map.Entry<ItemStack, TransactionType> entry : targets.entrySet()) {
            ItemStack stack = entry.getKey();
            TransactionType txType = entry.getValue();
            if (stack == null || txType == null) continue;

            int slot = slotByStack.getOrDefault(stack, -1);
            String productId = ProductInfo.fromItemStack(stack).map(ProductInfo::getProductId).orElse("UNKNOWN");
            String displayName = Util.stripFormatCodes(stack.getHoverName().getString());
            captured.add(new TargetEntry(slot, productId, displayName, stack.getCount(), txType));
        }

        captured.sort(Comparator
                .comparingInt((TargetEntry target) -> target.slot() >= 0 ? target.slot() : Integer.MAX_VALUE)
                .thenComparing(TargetEntry::productId)
                .thenComparing(Comparator.comparingInt(TargetEntry::count).reversed()));
        return List.copyOf(captured);
    }

    private static @NotNull SellableSnapshot snapshotOf(
            @NotNull SellDataState state,
            @NotNull String screenId,
            @Nullable String screenType,
            @NotNull String title) {
        return new SellableSnapshot(
                screenId,
                screenType,
                title,
                System.currentTimeMillis(),
                state.instantSell(),
                state.sellSacks(),
                state.observedTax(),
                captureTargets(state.targets()));
    }

    /** Captures a point-in-time snapshot of the current sellable item state. */
    public static @NotNull SellableSnapshot captureLiveSnapshot() {
        String screenId = ScreenManager.getInstance().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID);
        String screenType = ScreenManager.getInstance().current()
                .flatMap(ScreenContext::type)
                .map(ScreenType::name)
                .orElse(null);
        String title = Util.stripFormatCodes(ContainerManager.getTitle().orElse(""));

        return snapshotOf(STATE.get(), screenId, screenType, title);
    }

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP =
            SNAPSHOTS.provider(DebugDumpTopic.SCREEN_SELLABLE, SellableAPI::captureLiveSnapshot);

    public static @NotNull DebugDumpBuilder.RootDump buildLiveDebugDump() {
        return SNAPSHOTS.buildLiveDump(SellableAPI::captureLiveSnapshot);
    }

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDumpForScreenId(@Nullable String id) {
        return SNAPSHOTS.buildDumpForScreenId(id, SellableAPI::captureLiveSnapshot);
    }

    private static DebugDumpBuilder.RootDump buildDebugDump(String title, SellableSnapshot snapshot) {
        String typeLabel = snapshot.screenType() != null ? snapshot.screenType() : "unknown";
        String screenLabel = "[%s] %s (\"%s\")".formatted(snapshot.screenId(), typeLabel, snapshot.title());

        var root = DebugDumpBuilder.root(title);
        root.field("Screen", screenLabel)
                .field("Captured", TimeUtil.formatTimestampWithAge(snapshot.capturedAtMs()));
        if (snapshot.observedTax() != null) {
            root.field("Observed Tax", snapshot.observedTax());
        }
        root.list("Targets (" + snapshot.targets().size() + " stacks)", list -> {
                    if (snapshot.targets().isEmpty()) {
                        list.item("none");

                        return;
                    }

                    for (TargetEntry target : snapshot.targets()) {
                        list.item(target.describe());
                    }
                });

        appendSellableList(root, "InstantSell", snapshot.instantSell());
        appendSellableList(root, "SellSacks", snapshot.sellSacks());

        return root;
    }

    private static void appendSellableList(
            DebugDumpBuilder.RootDump root,
            String label,
            @Nullable SellableItemList listData) {
        if (listData == null) {
            root.field(label, "not parsed (button absent)");
            return;
        }

        List<OrderInfo> items = listData.items();
        Optional<SellableItemList.OtherItems> other = listData.otherItems();
        String summary = "%d items%s".formatted(
                items.size(),
                other.map(otherItems -> " + %dx other (%s coins)".formatted(otherItems.volume(), Describable.formatPrice(otherItems.totalValue())))
                        .orElse(""));

        root.list(label + " (" + summary + ")", list -> {
            if (items.isEmpty() && other.isEmpty()) {
                list.item("empty");
                return;
            }

            for (OrderInfo item : items) {
                double estTotal = item.volume() * item.getPricePerItem();

                list.item("%s %dx@%s (%s coins)".formatted(
                        item.productId(),
                        item.volume(),
                        item.price().describe(),
                        Describable.formatPrice(estTotal)));
            }

            other.ifPresent(otherItems -> list.item("Other items: %dx (%s coins)".formatted(otherItems.volume(), Describable.formatPrice(otherItems.totalValue()))));
        });
    }

    public static final class InstantSell {
        private InstantSell() {}

        public static boolean hasResult() {
            return STATE.get().instantSell() != null;
        }

        public static List<OrderInfo> orders() {
            var cache = STATE.get().instantSell();

            return cache != null ? cache.items() : List.of();
        }

        public static Optional<SellableItemList.OtherItems> otherItems() {
            var cache = STATE.get().instantSell();

            return cache != null ? cache.otherItems() : Optional.empty();
        }

        public static void parse(ItemInfo item, ScreenContext context, Optional<ProfileKey> keyOpt) {
            TaxRate observedTax = null;
            SellableItemList result;

            if (context.is(BazaarScreenType.PRODUCT_PAGE)) {
                var parsedOpt = InstantSellParser.parseProductPageOrder(item);
                if (parsedOpt.isPresent()) {
                    var parsed = parsedOpt.get();
                    observedTax = parsed.observedTax().orElse(null);
                    if (observedTax != null) {
                        TaxRate capturedTax = observedTax;
                        keyOpt.ifPresent(key -> TaxContext.reconcileObservedTax(capturedTax, key));
                    }
                    result = parsed.toSellableList();
                } else {
                    result = SellableItemList.EMPTY;
                }
            } else {
                result = InstantSellParser.parseInstantSellOrders(item);
            }

            TaxRate finalObservedTax = observedTax;
            STATE.updateAndGet(data -> new SellDataState(result, data.sellSacks(), finalObservedTax, SellDataState.newTargetsMap()));
        }
    }

    public static final class SellSacks {
        private SellSacks() {}

        public static boolean hasResult() {
            return STATE.get().sellSacks() != null;
        }

        public static List<OrderInfo> orders() {
            var cache = STATE.get().sellSacks();

            return cache != null ? cache.items() : List.of();
        }

        public static Optional<SellableItemList.OtherItems> otherItems() {
            var cache = STATE.get().sellSacks();

            return cache != null ? cache.otherItems() : Optional.empty();
        }

        public static void parse(ItemInfo item) {
            var result = SellSacksParser.parseSackOrders(item);

            STATE.updateAndGet(data -> new SellDataState(data.instantSell(), result, data.observedTax(), data.targets()));
        }
    }

    public static final class Targets {
        private Targets() {}

        static void stamp(ItemStack stack, TransactionType type) {
            STATE.get().targets().put(stack, type);
        }

        public static Optional<TransactionType> get(ItemStack stack) {
            return Optional.ofNullable(STATE.get().targets().get(stack));
        }

        public static boolean containsKey(ItemStack stack) {
            return STATE.get().targets().containsKey(stack);
        }

        public static int count() {
            return STATE.get().targets().size();
        }

        public static void parse(ContainerLoadedEvent event, List<OrderInfo> orders, TransactionType type) {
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
                        .filter(product -> productIds.contains(product.getProductId()))
                        .ifPresent(product -> stamp(item, type));
            }
        }

        public static void parseOtherItems(ContainerLoadedEvent event, int volumeBound, TransactionType type) {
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

        private static boolean hasActiveBuyOrders(ProductInfo productInfo) {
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
    private void onContainerLoaded(ContainerLoadedEvent event) {
        clearAll();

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

        SNAPSHOTS.record(snapshotOf(
                STATE.get(),
                ScreenManager.getInstance().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID),
                context.type().map(ScreenType::name).orElse(null),
                event.getTitle()));
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onInventoryChange(PlayerInventoryChangeEvent event) {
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
    private void onScreenChange(ScreenChangeEvent.Post ignored) {
        clearAll();
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        clearAll();
        SNAPSHOTS.clear();
    }

    private void clearAll() {
        STATE.set(SellDataState.empty());
    }
}