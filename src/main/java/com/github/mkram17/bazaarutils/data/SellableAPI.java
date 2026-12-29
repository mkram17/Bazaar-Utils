package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.core.Priority;
import com.github.mkram17.bazaarutils.core.ScreenConstrained;
import com.github.mkram17.bazaarutils.core.module.BazaarUtilsModule;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.bazaar.components.SellableItemList;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarLayouts;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.capabilities.SellableLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.ProductInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.TransactionType;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.price.PriceInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.tax.TaxRate;
import com.github.mkram17.bazaarutils.utils.codecs.annotations.GenerateCodec;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.Debuggable;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.github.mkram17.bazaarutils.utils.minecraft.ItemInfo;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenContext;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenType;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;

import com.google.common.collect.MapMaker;
import it.unimi.dsi.fastutil.objects.Reference2IntMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.PlayerInventoryChangeEvent;
import tech.thatgravyboat.skyblockapi.api.profile.items.sacks.SacksAPI;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.Set;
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
@NullMarked
@BazaarUtilsModule(priority = Priority.HIGH)
public final class SellableAPI implements ScreenConstrained {
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarLayouts.screensOf(SellableLayout.class);
    private static final int SNAPSHOT_CAPACITY = 16;

    private static final AtomicReference<SellDataState> STATE = new AtomicReference<>(SellDataState.empty());
    private static final BoundedHistory.Keyed<String, SellableScreenSnapshot> SNAPSHOTS =
            BoundedHistory.keyed(SNAPSHOT_CAPACITY, SellableScreenSnapshot::screenId);

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onContainerLoaded(ContainerLoadedEvent event) {
        STATE.set(SellDataState.empty());

        var keyOpt = ProfileKey.current();
        var context = event.asContext();

        BazaarLayouts.as(context, SellableLayout.class).ifPresent(layout -> {
            layout.resolveInstantSell(context).ifPresent(info -> {
                InstantSell.parse(info, layout, keyOpt);
                Targets.parse(event, InstantSell.orders(), TransactionType.INSTANT_SELL);

                if (layout.scansOtherItemsTargets()) {
                    InstantSell.otherItems().ifPresent(other ->
                            Targets.parseOtherItems(event, other.volume(), TransactionType.INSTANT_SELL));
                }
            });

            layout.resolveSellSacks(context).ifPresent(info -> SellSacks.parse(info, layout));
        });

        SNAPSHOTS.record(STATE.get().toSnapshot(
                ScreenManager.getInstance().currentScreenId().orElse(ScreenManager.UNKNOWN_SCREEN_ID),
                context.type().map(ScreenType::name).orElse(null),
                event.getTitle()));
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onInventoryChange(PlayerInventoryChangeEvent event) {
        SellDataState state = STATE.get();
        if (!state.hasInstantSell()) return;

        ItemStack item = event.getItem();
        if (state.hasTarget(item)) return;

        ProductInfo product = ProductInfo.fromItemStack(item).orElse(null);
        if (product == null) return;

        if (state.matchesInstantSellProduct(product.getProductId())
                || (state.scansOtherItemsTargets()
                        && state.instantSellOtherItems().isPresent()
                        && Targets.hasActiveBuyOrders(product))) {
            state.stampTarget(item, TransactionType.INSTANT_SELL);
        }
    }

    @Subscription
    private void onScreenChange(ScreenChangeEvent.Post ignored) {
        clearAll();
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(ProfileChangeEvent ignored) {
        clearAll();
        SNAPSHOTS.clear();
    }

    // ── Debug ─────────────────────────────────────────────────────────────────

    @DeveloperTool
    public static final DebugToggle SELLABLE_SCREEN_DUMP = DeveloperTools.toggle(
            "dumps/sellable_screen",
            "Enables pressing F9 on Sellable screens to copy a JSON snapshot to the clipboard."
    );

    public static final DebugDumpTopic TOPIC =
            DebugDumpTopic.of("screen/sellable", "Screen: Sellable", false);

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpEntry
            .keyedScreen(TOPIC, SNAPSHOTS.readOnly(), SellableAPI::captureActiveSnapshot)
            .withSnapshotExport(SCREENS, SellableScreenSnapshotCodec.CODEC, SELLABLE_SCREEN_DUMP);

    // ── Internal Helpers ──────────────────────────────────────────────────────

    private static Optional<SellableScreenSnapshot> captureActiveSnapshot() {
        ScreenContext context = ScreenManager.getInstance().current()
                .filter(SCREENS::matches)
                .orElse(null);
        if (context == null || SNAPSHOTS.find(context.id()).isEmpty()) return Optional.empty();

        String screenType = context.type().map(ScreenType::name).orElse(null);
        String title = Util.stripFormatCodes(ContainerManager.getTitle().orElse(""));

        return Optional.of(STATE.get().toSnapshot(context.id(), screenType, title));
    }

    private static void clearAll() {
        STATE.set(SellDataState.empty());
    }

    // ── Namespaces ────────────────────────────────────────────────────────────

    public static final class InstantSell {
        private InstantSell() {}

        public static boolean hasResult() {
            return STATE.get().hasInstantSell();
        }

        public static List<OrderInfo> orders() {
            return STATE.get().instantSellOrders();
        }

        public static Optional<SellableItemList.OtherItems> otherItems() {
            return STATE.get().instantSellOtherItems();
        }

        public static void parse(ItemInfo item, SellableLayout layout, Optional<ProfileKey> keyOpt) {
            SellableLayout.InstantSellResult parsed = layout.parseInstantSell(item);
            if (parsed.observedTax() != null) {
                keyOpt.ifPresent(key -> TaxAPI.reconcileObservedTax(parsed.observedTax(), key));
            }

            STATE.updateAndGet(data -> data.withInstantSell(
                    parsed.items(), parsed.observedTax(), layout.scansOtherItemsTargets()));
        }
    }

    public static final class SellSacks {
        private SellSacks() {}

        public static boolean hasResult() {
            return STATE.get().hasSellSacks();
        }

        public static List<OrderInfo> orders() {
            return STATE.get().sellSacksOrders();
        }

        public static Optional<SellableItemList.OtherItems> otherItems() {
            return STATE.get().sellSacksOtherItems();
        }

        public static void parse(ItemInfo item, SellableLayout layout) {
            SellableItemList result = layout.parseSellSacks(item);

            STATE.updateAndGet(data -> data.withSellSacks(result));
        }
    }

    public static final class Targets {
        private Targets() {}

        static void stamp(ItemStack stack, TransactionType type) {
            STATE.get().stampTarget(stack, type);
        }

        public static Optional<TransactionType> get(ItemStack stack) {
            return Optional.ofNullable(STATE.get().target(stack));
        }

        public static boolean containsKey(ItemStack stack) {
            return STATE.get().hasTarget(stack);
        }

        public static int count() {
            return STATE.get().targetCount();
        }

        public static void parse(ContainerLoadedEvent event, List<OrderInfo> orders, TransactionType type) {
            if (orders.isEmpty()) return;

            Minecraft client = Minecraft.getInstance();
            if (client.player == null) return;

            Set<String> productIds = orders.stream()
                    .map(OrderInfo::getProductId)
                    .collect(Collectors.toSet());

            for (Slot slot : event.getLivePlayerSlots()) {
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
            for (Slot slot : event.getLivePlayerSlots()) {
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
}

// ── State & Debug Snapshot Types ──────────────────────────────────────────────

@NullMarked
record SellDataState(
        @Nullable SellableItemList instantSell,
        @Nullable SellableItemList sellSacks,
        @Nullable TaxRate observedTax,
        boolean scansOtherItemsTargets,
        Map<ItemStack, TransactionType> targets
) {
    static SellDataState empty() {
        return new SellDataState(null, null, null, false, newTargetsMap());
    }

    SellDataState withInstantSell(
            SellableItemList instantSell,
            @Nullable TaxRate observedTax,
            boolean scansOtherItemsTargets
    ) {
        return new SellDataState(instantSell, sellSacks, observedTax, scansOtherItemsTargets, newTargetsMap());
    }

    SellDataState withSellSacks(SellableItemList sellSacks) {
        return new SellDataState(instantSell, sellSacks, observedTax, scansOtherItemsTargets, targets);
    }

    boolean hasInstantSell() {
        return instantSell != null;
    }

    List<OrderInfo> instantSellOrders() {
        return instantSell != null ? instantSell.items() : List.of();
    }

    Optional<SellableItemList.OtherItems> instantSellOtherItems() {
        return instantSell != null ? instantSell.otherItems() : Optional.empty();
    }

    boolean matchesInstantSellProduct(String productId) {
        return instantSell != null
                && instantSell.items().stream().anyMatch(order -> order.getProductId().equals(productId));
    }

    boolean hasSellSacks() {
        return sellSacks != null;
    }

    List<OrderInfo> sellSacksOrders() {
        return sellSacks != null ? sellSacks.items() : List.of();
    }

    Optional<SellableItemList.OtherItems> sellSacksOtherItems() {
        return sellSacks != null ? sellSacks.otherItems() : Optional.empty();
    }

    void stampTarget(ItemStack stack, TransactionType type) {
        targets.put(stack, type);
    }

    @Nullable TransactionType target(ItemStack stack) {
        return targets.get(stack);
    }

    boolean hasTarget(ItemStack stack) {
        return targets.containsKey(stack);
    }

    int targetCount() {
        return targets.size();
    }

    SellableScreenSnapshot toSnapshot(String screenId, @Nullable String screenType, String title) {
        return SellableScreenSnapshot.of(this, screenId, screenType, title);
    }

    private static Map<ItemStack, TransactionType> newTargetsMap() {
        return new MapMaker().weakKeys().concurrencyLevel(1).makeMap();
    }
}

@NullMarked
@GenerateCodec
record SellableScreenSnapshot(
        String screenId,
        @Nullable String screenType,
        String title,
        long capturedAtMs,
        @Nullable SellableItemList instantSell,
        @Nullable SellableItemList sellSacks,
        @Nullable TaxRate observedTax,
        List<TargetEntry> targets
) implements Debuggable.ScreenSnapshot {
    SellableScreenSnapshot {
        targets = List.copyOf(targets);
    }

    static SellableScreenSnapshot of(
            SellDataState state,
            String screenId,
            @Nullable String screenType,
            String title
    ) {
        return new SellableScreenSnapshot(
                screenId,
                screenType,
                title,
                System.currentTimeMillis(),
                state.instantSell(),
                state.sellSacks(),
                state.observedTax(),
                TargetEntry.captureAll(state.targets()));
    }

    int targetCount() {
        return targets.size();
    }

    @Override
    public String suggestionSummary() {
        String typeName = screenType != null ? screenType : "UNKNOWN";

        return "%s (\"%s\") · %d targets".formatted(typeName, title, targetCount());
    }

    @Override
    public void writeDebug(DebugBuilder dump) {
        String typeLabel = screenType != null ? screenType : "unknown";
        String screenLabel = "[%s] %s (\"%s\")".formatted(screenId, typeLabel, title);

        dump.field("Screen", screenLabel)
                .timestamp("Captured", capturedAtMs)
                .fieldIfPresent("Observed Tax", observedTax)
                .list("Targets (" + targets.size() + " stacks)", targets,
                        (list, target) -> list.item(target.describe()));

        appendSellableSection(dump, "InstantSell", instantSell);
        appendSellableSection(dump, "SellSacks", sellSacks);
    }

    private static void appendSellableSection(
            DebugBuilder dump,
            String label,
            @Nullable SellableItemList listData
    ) {
        if (listData == null) {
            dump.field(label, "not parsed (button absent)");

            return;
        }

        dump.section(label + " (" + listData.describe() + ")", listData);
    }

    @GenerateCodec
    record TargetEntry(
            int slot,
            String productId,
            String displayName,
            int count,
            TransactionType transactionType
    ) implements Describable {
        static List<TargetEntry> captureAll(Map<ItemStack, TransactionType> targets) {
            if (targets.isEmpty()) return List.of();

            Reference2IntMap<ItemStack> slotByStack = indexPlayerInventory();
            List<TargetEntry> captured = new ArrayList<>(targets.size());
            for (Map.Entry<ItemStack, TransactionType> entry : targets.entrySet()) {
                ItemStack stack = entry.getKey();
                TransactionType txType = entry.getValue();

                int slot = slotByStack.getInt(stack);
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

        private static Reference2IntMap<ItemStack> indexPlayerInventory() {
            Reference2IntMap<ItemStack> slotByStack = new Reference2IntOpenHashMap<>();
            slotByStack.defaultReturnValue(-1);

            var player = Minecraft.getInstance().player;
            if (player == null) return slotByStack;

            var inventory = player.getInventory();
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (!stack.isEmpty()) {
                    slotByStack.putIfAbsent(stack, i);
                }
            }

            return slotByStack;
        }

        @Override
        public String describe() {
            if (slot >= 0) {
                return "[slot %d] %s (\"%s\") x%d [%s]".formatted(slot, productId, displayName, count, transactionType);
            }

            return "%s (\"%s\") x%d [%s]".formatted(productId, displayName, count, transactionType);
        }
    }
}
