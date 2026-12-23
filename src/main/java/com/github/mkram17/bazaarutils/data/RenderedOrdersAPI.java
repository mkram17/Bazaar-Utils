package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.SessionDumpStorage;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.GenerationKeyed;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
import com.github.mkram17.bazaarutils.features.debug.DeveloperTools;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderDumpFormatter;
import com.github.mkram17.bazaarutils.utils.debug.DebugBuilder;
import com.github.mkram17.bazaarutils.utils.debug.DebugDump;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpEntry;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.DebugScreenSnapshot;
import com.github.mkram17.bazaarutils.utils.debug.DeveloperTool;
import com.mojang.blaze3d.platform.InputConstants;
import tech.thatgravyboat.skyblockapi.utils.devutils.entries.DebugToggle;
import com.github.mkram17.bazaarutils.utils.BoundedHistory;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.UnitCount;
import com.github.mkram17.bazaarutils.utils.debug.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.debug.ErrorReport;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.location.ServerDisconnectEvent;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;
import tech.thatgravyboat.skyblockapi.api.events.screen.ScreenKeyPressedEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * O(1) slot → order view of the Bazaar Orders page.
 *
 * <p>While the Orders page is open, {@link #update} seals a {@link State.FrozenPage} so background
 * fills, expiries, and co-op changes never mutate the rendered slot state (except explicit
 * claim removals via {@link #projectRemoval}). Leaving the Orders page or switching profiles
 * clears the frozen page, falling back to a lazy cached projection of {@link UserOrdersStorage}.
 */
@Module
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained, GenerationKeyed {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final State STATE = new State();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static @NotNull Optional<Order> get(int slot) {
        return STATE.get(slot);
    }

    /** Returns the unmodifiable slot → order map for the open Orders page, or the live projected layout while closed. */
    public static @NotNull Map<Integer, Order> bySlot() {
        return STATE.bySlot();
    }

    /** Flat list of orders that fed the current slot map. Empty when no profile is active. */
    public static @NotNull List<Order> orders() {
        return STATE.orders();
    }

    /** The profile key the current view belongs to. */
    public static @NotNull Optional<ProfileKey> key() {
        return STATE.key();
    }

    /** Returns {@code true} while a sealed Orders page snapshot is active. */
    public static boolean isOpen() {
        return STATE.isOpen();
    }

    /** Bumped atomically every time the active slot → order mapping changes. */
    public static @NotNull GenerationKeyed.Token generation() {
        return STATE.generation();
    }

    @Override
    public @NotNull GenerationKeyed.Token getGeneration() {
        return generation();
    }

    /**
     * Seals the confirmed per-slot layout from one Orders page reconciliation and records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history.
     */
    public static void update(
            @NotNull Map<Integer, Order> onScreenBySlot,
            @NotNull List<Order> orders,
            @NotNull ProfileKey key,
            @NotNull List<ParsedEntrySnapshot> parsedEntries,
            @NotNull List<RequestSnapshot> pendingRequests,
            @NotNull String screenId,
            @NotNull String title
    ) {
        STATE.update(onScreenBySlot, orders, key, parsedEntries, pendingRequests, screenId, title);
    }

    /**
     * Projects a confirmed terminal order removal (e.g. a filled claim reconciled from chat)
     * onto the frozen open snapshot without reading {@link UserOrdersStorage}. Remaining frozen
     * {@link Order} objects stay insulated from background mutations while shifting forward to
     * match Hypixel's post-claim menu layout until the refreshed screen's {@link #update} arrives.
     */
    public static void projectRemoval(@NotNull ProfileKey key, @NotNull UUID orderId) {
        STATE.projectRemoval(key, orderId);
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    @Subscription(priority = Priority.HIGH)
    private void onScreenChange(@NotNull ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            STATE.clearFrozen();
        }
    }

    @Subscription(priority = Priority.FIRST)
    private void onProfileChange(@NotNull ProfileChangeEvent ignored) {
        STATE.clearAll();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(@NotNull ServerDisconnectEvent ignored) {
        STATE.clearAll();
    }

    @Subscription
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onDumpHotkey(@NotNull ScreenKeyPressedEvent.Pre event) {
        if (event.getKey() != InputConstants.KEY_F9 || !ORDERS_SCREEN_DUMP.get()) return;

        event.cancel();
        SessionDumpStorage.copySnapshot(
                DebugDumpTopic.SCREEN_ORDERS,
                OrdersSnapshot.CODEC,
                STATE.captureActiveSnapshot()
        );
    }

    // ── Debug Dumps & Snapshots ───────────────────────────────────────────────

    @DeveloperTool
    public static final DebugToggle ORDERS_SCREEN_DUMP = DeveloperTools.toggle(
            "dumps/orders_screen",
            "Enables pressing F9 on the Orders screen to copy a JSON snapshot to the clipboard."
    );

    @DebugDump
    public static final DebugDumpEntry DUMP = DebugDumpTopic.SCREEN_ORDERS.keyedScreen(
            STATE.snapshots(),
            STATE::captureActiveSnapshot
    );

    /**
     * Instantiable state backing {@link RenderedOrdersAPI}.
     *
     * <p>Holds the sealed {@link FrozenPage} while the Orders page is open, falls back to a lazy
     * cached projection of {@link UserOrdersStorage} while closed, and tracks recent screen snapshots.
     */
    public static final class State implements GenerationKeyed {
        private static final GenerationKeyed.Token EMPTY_GENERATION = GenerationKeyed.Token.initial();

        private final GenerationKeyed.Counter generation = GenerationKeyed.counter();
        private final AtomicReference<@Nullable FrozenPage> frozen = new AtomicReference<>();
        private final AtomicReference<@Nullable LiveView> liveCache = new AtomicReference<>();
        private static final int SNAPSHOT_CAPACITY = 16;
        private final BoundedHistory.Keyed<String, OrdersSnapshot> snapshots = BoundedHistory.keyed(SNAPSHOT_CAPACITY, OrdersSnapshot::screenId);

        public @NotNull Optional<Order> get(int slot) {
            return Optional.ofNullable(bySlot().get(slot));
        }

        public @NotNull Map<Integer, Order> bySlot() {
            FrozenPage page = frozen.get();
            if (page != null) return page.bySlot();

            LiveView live = liveView();
            return live != null ? live.bySlot() : Map.of();
        }

        public @NotNull List<Order> orders() {
            FrozenPage page = frozen.get();
            if (page != null) return page.orders();

            LiveView live = liveView();
            return live != null ? live.orders() : List.of();
        }

        public @NotNull Optional<ProfileKey> key() {
            FrozenPage page = frozen.get();
            if (page != null) return Optional.of(page.key());

            LiveView live = liveView();
            return live != null ? Optional.of(live.key()) : Optional.empty();
        }

        public boolean isOpen() {
            return frozen.get() != null;
        }

        public @NotNull GenerationKeyed.Token generation() {
            FrozenPage page = frozen.get();
            if (page != null) return page.generation();

            LiveView live = liveView();
            return live != null ? live.generation() : EMPTY_GENERATION;
        }

        @Override
        public @NotNull GenerationKeyed.Token getGeneration() {
            return generation();
        }

        public void update(
                @NotNull Map<Integer, Order> onScreenBySlot,
                @NotNull List<Order> orders,
                @NotNull ProfileKey key,
                @NotNull List<ParsedEntrySnapshot> parsedEntries,
                @NotNull List<RequestSnapshot> pendingRequests,
                @NotNull String screenId,
                @NotNull String title
        ) {
            String cleanTitle = Util.stripFormatCodes(title);
            Map<Integer, Order> slotCopy = Map.copyOf(onScreenBySlot);
            List<Order> orderCopy = List.copyOf(orders);
            List<ParsedEntrySnapshot> parsedCopy = parsedEntries.stream()
                    .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                    .toList();
            List<RequestSnapshot> requestCopy = List.copyOf(pendingRequests);

            FrozenPage next = new FrozenPage(
                    generation.bump(),
                    screenId,
                    cleanTitle,
                    slotCopy,
                    orderCopy,
                    key,
                    parsedCopy,
                    requestCopy);
            frozen.set(next);

            snapshots.record(snapshotOf(next, System.currentTimeMillis()));

            LOG.info("[{}] Orders screen [{}] \"{}\" — {} slot(s) confirmed ({} parsed, {} pending request(s))",
                    key.profileName(), screenId, cleanTitle, slotCopy.size(), parsedCopy.size(), requestCopy.size());
        }

        public void projectRemoval(@NotNull ProfileKey key, @NotNull UUID orderId) {
            frozen.updateAndGet(page -> page != null && key.equals(page.key())
                    ? withoutOrder(page, orderId)
                    : page);
        }

        public void clearFrozen() {
            frozen.set(null);
        }

        public void clearAll() {
            frozen.set(null);
            liveCache.set(null);
            snapshots.clear();
        }

        public @NotNull BoundedHistory.KeyedView<String, OrdersSnapshot> snapshots() {
            return snapshots.readOnly();
        }

        public @NotNull Optional<OrdersSnapshot> captureActiveSnapshot() {
            FrozenPage page = frozen.get();
            return page != null
                    ? Optional.of(snapshotOf(page, System.currentTimeMillis()))
                    : Optional.empty();
        }

        private @NotNull FrozenPage withoutOrder(@NotNull FrozenPage page, @NotNull UUID orderId) {
            List<Order> remaining = page.orders().stream()
                    .filter(order -> !order.id().equals(orderId))
                    .toList();
            if (remaining.size() == page.orders().size()) return page;

            List<Order> reindexed = List.copyOf(OrdersPageLayout.reindexActive(remaining));
            SlotIndexResult indexed = indexVisible(reindexed);
            return new FrozenPage(
                    generation.bump(),
                    page.screenId(),
                    page.title(),
                    indexed.bySlot(),
                    reindexed,
                    page.key(),
                    page.parsedEntries(),
                    page.pendingRequests());
        }

        private @Nullable LiveView liveView() {
            ProfileKey key = ProfileKey.current().orElse(null);
            if (key == null) return null;

            long storageVersion = UserOrdersStorage.version();
            LiveView cached = liveCache.get();
            if (cached != null && cached.storageVersion() == storageVersion && key.equals(cached.key())) {
                return cached;
            }

            List<Order> orders = UserOrdersStorage.active(key);
            SlotIndexResult indexed = indexVisible(orders);
            LiveView next = new LiveView(generation.bump(), storageVersion, key, indexed.bySlot(), orders);
            if (liveCache.compareAndSet(cached, next)) {
                String latestScreenId = snapshots.latest().map(OrdersSnapshot::screenId).orElse(null);
                reportCollisions(indexed.collisions(), key, orders, latestScreenId);
            }
            return next;
        }

        private static @NotNull SlotIndexResult indexVisible(@NotNull List<Order> orders) {
            Map<Integer, Order> map = new HashMap<>();
            List<SlotCollision> collisions = null;

            for (Order order : orders) {
                if (!order.isActionable() || !order.slotPosition().isVisible()) continue;

                int slot = order.slotPosition().indexIfVisible().getAsInt();
                Order previous = map.put(slot, order);
                if (previous != null) {
                    if (collisions == null) collisions = new ArrayList<>();
                    collisions.add(new SlotCollision(slot, previous, order));
                }
            }

            return new SlotIndexResult(
                    Map.copyOf(map),
                    collisions == null ? List.of() : List.copyOf(collisions));
        }

        private static void reportCollisions(
                @NotNull List<SlotCollision> collisions,
                @Nullable ProfileKey key,
                @NotNull List<Order> orders,
                @Nullable String latestScreenId) {
            if (collisions.isEmpty()) return;

            long visibleActionableCount = orders.stream()
                    .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                    .count();
            String profileName = key != null ? key.profileName() : "<none>";

            for (SlotCollision collision : collisions) {
                ErrorReport report = ErrorReport.create()
                        .field("slot", collision.slot())
                        .field("profile", profileName)
                        .field("existing", collision.existing())
                        .field("replacement", collision.replacement())
                        .field("visibleActionableCount", visibleActionableCount)
                        .field("totalOrdersCount", orders.size())
                        .field("latestScreenId", latestScreenId != null ? latestScreenId : "none")
                        .attach(DebugDumpTopic.RESOLUTION, DebugDumpTopic.REQUESTS);
                PlayerChat.error(
                        LOG,
                        "rendered-orders-slot-collision",
                        "Duplicate Orders screen slot collision detected at slot #" + collision.slot(),
                        report);
            }
        }

        private static @NotNull OrdersSnapshot snapshotOf(@NotNull FrozenPage page, long capturedAtMs) {
            List<Order> offScreen = page.orders().stream()
                    .filter(order -> !order.isVisible())
                    .toList();

            return new OrdersSnapshot(
                    page.screenId(),
                    page.title(),
                    capturedAtMs,
                    page.key().profileName(),
                    page.bySlot(),
                    offScreen,
                    page.parsedEntries(),
                    page.pendingRequests());
        }

        private record FrozenPage(
                @NotNull GenerationKeyed.Token generation,
                @NotNull String screenId,
                @NotNull String title,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders,
                @NotNull ProfileKey key,
                @NotNull List<ParsedEntrySnapshot> parsedEntries,
                @NotNull List<RequestSnapshot> pendingRequests
        ) {}

        private record LiveView(
                @NotNull GenerationKeyed.Token generation,
                long storageVersion,
                @NotNull ProfileKey key,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders
        ) {}

        private record SlotCollision(int slot, @NotNull Order existing, @NotNull Order replacement) {}

        private record SlotIndexResult(@NotNull Map<Integer, Order> bySlot, @NotNull List<SlotCollision> collisions) {}
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    public record ParsedEntrySnapshot(
            int slot,
            @NotNull OrderInfo info,
            @NotNull UnitCount fill,
            @NotNull UnitCount claimable,
            @NotNull OrderAttribution attribution,
            @NotNull OrderStatus observedStatus,
            @Nullable Long expiresAt,
            int contributorCount,
            boolean contributorsTruncated
    ) {
        public static final Codec<ParsedEntrySnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(ParsedEntrySnapshot::slot),
                OrderInfo.CODEC.fieldOf("info").forGetter(ParsedEntrySnapshot::info),
                UnitCount.CODEC.fieldOf("fill").forGetter(ParsedEntrySnapshot::fill),
                UnitCount.CODEC.fieldOf("claimable").forGetter(ParsedEntrySnapshot::claimable),
                OrderAttribution.CODEC.fieldOf("attribution").forGetter(ParsedEntrySnapshot::attribution),
                OrderStatus.CODEC.fieldOf("observedStatus").forGetter(ParsedEntrySnapshot::observedStatus),
                Codec.LONG.optionalFieldOf("expiresAt").forGetter(snapshot -> Optional.ofNullable(snapshot.expiresAt())),
                Codec.INT.fieldOf("contributorCount").forGetter(ParsedEntrySnapshot::contributorCount),
                Codec.BOOL.fieldOf("contributorsTruncated").forGetter(ParsedEntrySnapshot::contributorsTruncated)
        ).apply(instance, (slot, info, fill, claimable, attribution, observedStatus, expiresAt, contributorCount, contributorsTruncated) ->
                new ParsedEntrySnapshot(
                        slot,
                        info,
                        fill,
                        claimable,
                        attribution,
                        observedStatus,
                        expiresAt.orElse(null),
                        contributorCount,
                        contributorsTruncated)));

        public static @NotNull ParsedEntrySnapshot from(@NotNull ParsedPageOrder entry) {
            Integer slotIndex = entry.item() != null ? entry.item().slotIndex() : null;

            return new ParsedEntrySnapshot(
                    slotIndex != null ? slotIndex : -1,
                    entry.info(),
                    entry.fill(),
                    entry.claimable(),
                    entry.attribution(),
                    entry.observedStatus(),
                    entry.expiresAt().orElse(null),
                    entry.contributors().contributions().size(),
                    entry.contributors().truncated());
        }
    }

    /** Codec-serializable view of one pending {@link OrderRequest} at Orders page load. */
    public record RequestSnapshot(
            @NotNull String id,
            @NotNull String type,
            long timestamp,
            @NotNull String productId,
            @NotNull String description
    ) implements Describable {
        public static final Codec<RequestSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("id").forGetter(RequestSnapshot::id),
                Codec.STRING.fieldOf("type").forGetter(RequestSnapshot::type),
                Codec.LONG.fieldOf("timestamp").forGetter(RequestSnapshot::timestamp),
                Codec.STRING.fieldOf("productId").forGetter(RequestSnapshot::productId),
                Codec.STRING.fieldOf("description").forGetter(RequestSnapshot::description)
        ).apply(instance, RequestSnapshot::new));

        public static @NotNull RequestSnapshot from(@NotNull OrderRequest<?> request) {
            return new RequestSnapshot(
                    request.id().toString(),
                    request.getClass().getSimpleName(),
                    request.timestamp(),
                    request.productId(),
                    request.describe());
        }

        @Override
        public @NotNull String describe() {
            return "[%s] %s".formatted(id.length() >= 8 ? id.substring(0, 8) : id, description);
        }
    }

    public record OrdersSnapshot(
            @NotNull String screenId,
            @NotNull String title,
            long capturedAtMs,
            @Nullable String profileName,
            @NotNull Map<Integer, Order> bySlot,
            @NotNull List<Order> offScreenOrders,
            @NotNull List<ParsedEntrySnapshot> parsedEntries,
            @NotNull List<RequestSnapshot> pendingRequests
    ) implements DebugScreenSnapshot {
        private static final Codec<Map<Integer, Order>> BY_SLOT_CODEC = Codec.unboundedMap(
                Codec.STRING.xmap(Integer::parseInt, Object::toString),
                Order.CODEC);

        public static final Codec<OrdersSnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("screenId").forGetter(OrdersSnapshot::screenId),
                Codec.STRING.fieldOf("title").forGetter(OrdersSnapshot::title),
                Codec.LONG.fieldOf("capturedAtMs").forGetter(OrdersSnapshot::capturedAtMs),
                Codec.STRING.optionalFieldOf("profileName").forGetter(snapshot -> Optional.ofNullable(snapshot.profileName())),
                BY_SLOT_CODEC.fieldOf("bySlot").forGetter(OrdersSnapshot::bySlot),
                Order.CODEC.listOf().optionalFieldOf("offScreenOrders", List.of()).forGetter(OrdersSnapshot::offScreenOrders),
                ParsedEntrySnapshot.CODEC.listOf().fieldOf("parsedEntries").forGetter(OrdersSnapshot::parsedEntries),
                RequestSnapshot.CODEC.listOf().fieldOf("pendingRequests").forGetter(OrdersSnapshot::pendingRequests)
        ).apply(instance, (screenId, title, capturedAtMs, profileName, bySlot, offScreenOrders, parsedEntries, pendingRequests) ->
                new OrdersSnapshot(screenId, title, capturedAtMs, profileName.orElse(null), bySlot, offScreenOrders, parsedEntries, pendingRequests)));

        public OrdersSnapshot {
            bySlot = Map.copyOf(bySlot);
            offScreenOrders = List.copyOf(offScreenOrders);
            parsedEntries = List.copyOf(parsedEntries);
            pendingRequests = List.copyOf(pendingRequests);
        }

        @Override
        public @NotNull String suggestionSummary() {
            return "\"%s\" · %d slots".formatted(title, bySlot.size());
        }

        @Override
        public void appendTo(@NotNull DebugBuilder dump) {
            List<Map.Entry<Integer, Order>> sortedSlots = bySlot.entrySet().stream()
                    .sorted(Map.Entry.comparingByKey())
                    .toList();
            List<ParsedEntrySnapshot> sortedParsed = parsedEntries.stream()
                    .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                    .toList();

            dump.field("Screen", "[%s] \"%s\"".formatted(screenId, title))
                    .timestamp("Captured", capturedAtMs)
                    .field("Profile", profileName != null ? profileName : "<none>")
                    .list("Rendered Slots (" + bySlot.size() + ")", sortedSlots, (list, entry) ->
                            list.item("slot %d: %s".formatted(entry.getKey(), OrderDumpFormatter.orderHeader(entry.getValue())),
                                    item -> OrderDumpFormatter.appendFields(item, entry.getValue())));

            if (!offScreenOrders.isEmpty()) {
                dump.list("Off-Screen Orders (" + offScreenOrders.size() + ")", offScreenOrders, (list, order) ->
                        list.item("%s: %s".formatted(OrderDumpFormatter.formatSlotValue(order.slotPosition()), OrderDumpFormatter.orderHeader(order)),
                                item -> OrderDumpFormatter.appendFields(item, order)));
            }

            dump.list("Parsed Entries (" + parsedEntries.size() + ")", sortedParsed, (list, entry) -> {
                String header = "slot %d: %s %s @%s".formatted(
                        entry.slot(),
                        entry.info().productId(),
                        entry.info().side(),
                        entry.info().price().describe());
                list.item(header, item -> {
                    item.field("fill", "%s/%dx".formatted(entry.fill().describe(), entry.info().volume()));
                    item.field("claimable", entry.claimable().describe());
                    item.field("attrib", OrderDumpFormatter.formatAttribValue(entry.attribution()));
                    item.field("status", entry.observedStatus().describe());
                    item.field("contributors", entry.contributorCount() + (entry.contributorsTruncated() ? "+" : ""));
                    if (entry.expiresAt() != null) {
                        item.field("expires", TimeUtil.formatLocalTime(entry.expiresAt()));
                    }
                });
            });

            dump.list("Pending Requests at Load (" + pendingRequests.size() + ")", pendingRequests, (list, request) -> {
                long ageMs = Math.max(0L, capturedAtMs - request.timestamp());
                list.item(request.describe(), item ->
                        item.field("submitted", "%s (%dms before load)".formatted(TimeUtil.formatLocalTime(request.timestamp()), ageMs)));
            });
        }
    }
}
