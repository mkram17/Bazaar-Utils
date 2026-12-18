package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ScreenChangeEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.Priority;
import com.github.mkram17.bazaarutils.utils.ScreenConstrained;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.Util;
import com.github.mkram17.bazaarutils.utils.annotations.modules.DebugDump;
import com.github.mkram17.bazaarutils.utils.annotations.modules.Module;
import com.github.mkram17.bazaarutils.utils.bazaar.components.order.ParsedPageOrder;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenMatcher;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.BazaarScreenType;
import com.github.mkram17.bazaarutils.utils.bazaar.gui.layouts.OrdersPageLayout;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderQuantity;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dumps.DebugDumpTopic;
import com.github.mkram17.bazaarutils.utils.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.dumps.ScreenSnapshotHistory;
import com.github.mkram17.bazaarutils.utils.dumps.formatters.OrderDumpFormatter;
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
import tech.thatgravyboat.skyblockapi.api.events.profile.ProfileChangeEvent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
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
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);
    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.of(BazaarScreenType.ORDERS_PAGE);
    private static final State STATE = new State();

    // ── Public API ────────────────────────────────────────────────────────────

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static Optional<Order> get(int slot) {
        return STATE.get(slot);
    }

    /** Returns the unmodifiable slot → order map for the open Orders page, or the live projected layout while closed. */
    public static @NotNull Map<Integer, Order> bySlot() {
        return STATE.bySlot();
    }

    /** Flat list of orders that fed the current slot map. Empty when no profile is active. */
    public static List<Order> orders() {
        return STATE.orders();
    }

    /** The profile key the current view belongs to. */
    public static Optional<ProfileKey> key() {
        return STATE.key();
    }

    /** Returns {@code true} while a sealed Orders page snapshot is active. */
    public static boolean isOpen() {
        return STATE.isOpen();
    }

    /** Bumped atomically every time the active slot → order mapping changes. */
    public static long generation() {
        return STATE.generation();
    }

    /**
     * Seals the confirmed per-slot layout from one Orders page reconciliation and records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history.
     */
    public static void update(
            Map<Integer, Order> onScreenBySlot,
            List<Order> orders,
            @NotNull ProfileKey key,
            List<ParsedEntrySnapshot> parsedEntries,
            List<RequestSnapshot> pendingRequests,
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
    private void onScreenChange(ScreenChangeEvent.Post event) {
        if (event.getNewScreen() == null || !inCorrectScreen()) {
            STATE.clearFrozen();
        }
    }

    @Subscription(priority = Priority.HIGH)
    private void onProfileChange(ProfileChangeEvent ignored) {
        STATE.clearAll();
    }

    @Subscription(priority = Priority.HIGH)
    private void onServerDisconnect(ServerDisconnectEvent ignored) {
        STATE.clearAll();
    }

    // ── Debug Dumps & Snapshots ───────────────────────────────────────────────

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP = STATE.debugDumpProvider();

    /** Captures a point-in-time snapshot of the current rendered orders state. */
    public static @NotNull OrdersSnapshot captureLiveSnapshot() {
        return STATE.captureLiveSnapshot();
    }

    static DebugDumpBuilder.RootDump buildDebugDump(String title, OrdersSnapshot snapshot) {
        Map<Integer, Order> bySlot = snapshot.bySlot();
        List<Order> offScreenOrders = snapshot.offScreenOrders();
        List<ParsedEntrySnapshot> parsedEntries = snapshot.parsedEntries();
        List<RequestSnapshot> pendingRequests = snapshot.pendingRequests();

        var root = DebugDumpBuilder.root(title);
        root.field("Screen", "[%s] \"%s\"".formatted(snapshot.screenId(), snapshot.title()))
                .field("Captured", TimeUtil.formatTimestampWithAge(snapshot.capturedAtMs()))
                .field("Profile", snapshot.profileName() != null ? snapshot.profileName() : "<none>")
                .list("Rendered Slots (" + bySlot.size() + ")", list -> {
                    if (bySlot.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    bySlot.entrySet().stream()
                            .sorted(Map.Entry.comparingByKey())
                            .forEach(entry -> list.item(
                                    "slot %d: %s".formatted(entry.getKey(), OrderDumpFormatter.orderHeader(entry.getValue())),
                                    nested -> OrderDumpFormatter.appendOrderFields(nested, entry.getValue(), false)));
                });

        if (!offScreenOrders.isEmpty()) {
            root.list("Off-Screen Orders (" + offScreenOrders.size() + ")", list -> {
                for (Order order : offScreenOrders) {
                    list.item(
                            "%s: %s".formatted(OrderDumpFormatter.formatSlotValue(order.slotPosition()), OrderDumpFormatter.orderHeader(order)),
                            nested -> OrderDumpFormatter.appendOrderFields(nested, order, false));
                }
            });
        }

        root.list("Parsed Entries (" + parsedEntries.size() + ")", list -> {
                    if (parsedEntries.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    parsedEntries.stream()
                            .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                            .forEach(entry -> list.item(
                                    "slot %d: %s %s @%s".formatted(
                                            entry.slot(),
                                            entry.info().productId(),
                                            entry.info().side(),
                                            entry.info().price().describe()),
                                    nested -> {
                                        nested.field("fill", "%s/%dx".formatted(entry.fill().describe(), entry.info().volume()))
                                                .field("claimable", entry.claimable().describe())
                                                .field("attrib", OrderDumpFormatter.formatAttribValue(entry.attribution()))
                                                .field("status", entry.observedStatus().describe())
                                                .field("contributors", entry.contributorCount() + (entry.contributorsTruncated() ? "+" : ""));
                                        if (entry.expiresAt() != null) {
                                            nested.field("expires", TimeUtil.formatLocalTime(entry.expiresAt()));
                                        }
                                    }));
                })
                .list("Pending Requests at Load (" + pendingRequests.size() + ")", list -> {
                    if (pendingRequests.isEmpty()) {
                        list.item("none");
                        return;
                    }

                    for (RequestSnapshot request : pendingRequests) {
                        long ageMs = Math.max(0L, snapshot.capturedAtMs() - request.timestamp());
                        list.item(request.describe(), nested -> nested.field(
                                "submitted",
                                "%s (%dms before load)".formatted(TimeUtil.formatLocalTime(request.timestamp()), ageMs)));
                    }
                });

        return root;
    }

    /**
     * Instantiable state backing {@link RenderedOrdersAPI}.
     *
     * <p>Holds the sealed {@link FrozenPage} while the Orders page is open, falls back to a lazy
     * cached projection of {@link UserOrdersStorage} while closed, and tracks recent screen snapshots.
     */
    public static final class State {
        private final AtomicLong generation = new AtomicLong();
        private final AtomicReference<@Nullable FrozenPage> frozen = new AtomicReference<>();
        private final AtomicReference<@Nullable LiveView> liveCache = new AtomicReference<>();
        private final ScreenSnapshotHistory<OrdersSnapshot> snapshots = new ScreenSnapshotHistory<>(
                "Bazaar Utils - Screen: Orders",
                "No orders snapshot found for screen id ",
                OrdersSnapshot::screenId,
                RenderedOrdersAPI::buildDebugDump,
                (snapshot, now) -> "\"%s\" · %d slots · %s".formatted(
                        snapshot.title(), snapshot.bySlot().size(), TimeUtil.formatAge(now, snapshot.capturedAtMs())));

        public Optional<Order> get(int slot) {
            return Optional.ofNullable(bySlot().get(slot));
        }

        public @NotNull Map<Integer, Order> bySlot() {
            FrozenPage page = frozen.get();
            if (page != null) return page.bySlot();

            LiveView live = liveView();
            return live != null ? live.bySlot() : Map.of();
        }

        public List<Order> orders() {
            FrozenPage page = frozen.get();
            if (page != null) return page.orders();

            LiveView live = liveView();
            return live != null ? live.orders() : List.of();
        }

        public Optional<ProfileKey> key() {
            FrozenPage page = frozen.get();
            if (page != null) return Optional.of(page.key());

            LiveView live = liveView();
            return live != null ? Optional.of(live.key()) : Optional.empty();
        }

        public boolean isOpen() {
            return frozen.get() != null;
        }

        public long generation() {
            FrozenPage page = frozen.get();
            if (page != null) return page.generation();

            LiveView live = liveView();
            return live != null ? live.generation() : 0L;
        }

        public void update(
                Map<Integer, Order> onScreenBySlot,
                List<Order> orders,
                @NotNull ProfileKey key,
                List<ParsedEntrySnapshot> parsedEntries,
                List<RequestSnapshot> pendingRequests,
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
                    generation.incrementAndGet(),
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

        public @NotNull DebugDumpProvider debugDumpProvider() {
            return snapshots.provider(DebugDumpTopic.SCREEN_ORDERS, this::captureLiveSnapshot);
        }

        public @NotNull OrdersSnapshot captureLiveSnapshot() {
            long now = System.currentTimeMillis();
            FrozenPage page = frozen.get();
            if (page != null) return snapshotOf(page, now);

            LiveView live = liveView();
            if (live == null) {
                return new OrdersSnapshot(
                        ScreenManager.UNKNOWN_SCREEN_ID, "", now, null, Map.of(), List.of(), List.of(), List.of());
            }

            List<Order> offScreen = live.orders().stream()
                    .filter(order -> !order.isVisible())
                    .toList();
            return new OrdersSnapshot(
                    ScreenManager.UNKNOWN_SCREEN_ID,
                    "",
                    now,
                    live.key().profileName(),
                    live.bySlot(),
                    offScreen,
                    List.of(),
                    List.of());
        }

        private FrozenPage withoutOrder(@NotNull FrozenPage page, @NotNull UUID orderId) {
            List<Order> remaining = page.orders().stream()
                    .filter(order -> !order.id().equals(orderId))
                    .toList();
            if (remaining.size() == page.orders().size()) return page;

            List<Order> reindexed = List.copyOf(OrdersPageLayout.reindexActive(remaining));
            SlotIndexResult indexed = indexVisible(reindexed);
            return new FrozenPage(
                    generation.incrementAndGet(),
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
            LiveView next = new LiveView(generation.incrementAndGet(), storageVersion, key, indexed.bySlot(), orders);
            if (liveCache.compareAndSet(cached, next)) {
                reportCollisions(indexed.collisions(), key, orders);
            }
            return next;
        }

        private static SlotIndexResult indexVisible(List<Order> orders) {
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

        private static void reportCollisions(List<SlotCollision> collisions, @Nullable ProfileKey key, List<Order> orders) {
            if (collisions.isEmpty()) return;

            long visibleActionableCount = orders.stream()
                    .filter(order -> order.isActionable() && order.slotPosition().isVisible())
                    .count();
            String profileName = key != null ? key.profileName() : "<none>";

            for (SlotCollision collision : collisions) {
                PlayerChat.error(
                        LOG,
                        "rendered-orders-slot-collision",
                        "Duplicate Orders screen slot collision detected at slot #" + collision.slot(),
                        ErrorReport.create()
                                .field("slot", collision.slot())
                                .field("profile", profileName)
                                .field("existing", collision.existing())
                                .field("replacement", collision.replacement())
                                .field("visibleActionableCount", visibleActionableCount)
                                .field("totalOrdersCount", orders.size())
                                .attach(DebugDumpTopic.RESOLUTION));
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
                long generation,
                @NotNull String screenId,
                @NotNull String title,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders,
                @NotNull ProfileKey key,
                @NotNull List<ParsedEntrySnapshot> parsedEntries,
                @NotNull List<RequestSnapshot> pendingRequests
        ) {}

        private record LiveView(
                long generation,
                long storageVersion,
                @NotNull ProfileKey key,
                @NotNull Map<Integer, Order> bySlot,
                @NotNull List<Order> orders
        ) {}

        private record SlotCollision(int slot, Order existing, Order replacement) {}

        private record SlotIndexResult(Map<Integer, Order> bySlot, List<SlotCollision> collisions) {}
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    public record ParsedEntrySnapshot(
            int slot,
            @NotNull OrderInfo info,
            @NotNull OrderQuantity.Fill.Confirmed fill,
            @NotNull OrderQuantity.Claimable claimable,
            @NotNull OrderAttribution attribution,
            @NotNull OrderStatus observedStatus,
            @Nullable Long expiresAt,
            int contributorCount,
            boolean contributorsTruncated
    ) {
        public static final Codec<ParsedEntrySnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(ParsedEntrySnapshot::slot),
                OrderInfo.CODEC.fieldOf("info").forGetter(ParsedEntrySnapshot::info),
                OrderQuantity.Fill.CONFIRMED_CODEC.fieldOf("fill").forGetter(ParsedEntrySnapshot::fill),
                OrderQuantity.Claimable.CODEC.fieldOf("claimable").forGetter(ParsedEntrySnapshot::claimable),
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
    ) {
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
    }
}
