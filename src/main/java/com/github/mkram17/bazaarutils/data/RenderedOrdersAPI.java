package com.github.mkram17.bazaarutils.data;

import com.github.mkram17.bazaarutils.data.bazaar.pipeline.OrderRequest;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.BUListener;
import com.github.mkram17.bazaarutils.events.minecraft.ContainerLoadedEvent;
import com.github.mkram17.bazaarutils.events.predicates.OnlyBazaarScreen;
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
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderAttribution;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderFill;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderInfo;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.OrderStatus;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpBuilder;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ErrorReport;
import com.github.mkram17.bazaarutils.utils.dev.dumps.DebugDumpProvider;
import com.github.mkram17.bazaarutils.utils.dev.dumps.ScreenSnapshotHistory;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenManager;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.ScreenMatcher;
import com.github.mkram17.bazaarutils.utils.minecraft.gui.container.ContainerManager;
import com.github.mkram17.bazaarutils.utils.minecraft.player.PlayerChat;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import tech.thatgravyboat.skyblockapi.api.events.base.Subscription;
import tech.thatgravyboat.skyblockapi.api.events.base.predicates.OnlyOnSkyBlock;
import tech.thatgravyboat.skyblockapi.api.events.screen.ContainerCloseEvent;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

/**
 * O(1) slot → order index for the currently or most-recently rendered Orders page.
 *
 * <p>Two write paths, exclusive by the {@code open} flag in {@link RenderedState}:
 * {@link #update} stamps the confirmed per-slot layout from one reconciliation tick and
 * marks the index open; {@link #refresh} rebuilds from the committed order list but is a
 * no-op while open, preventing a storage-derived rebuild from regressing reconciliation
 * data within the same tick. {@link #forceRefresh} bypasses {@code open} on profile
 * switch so stale orders from an outgoing profile never remain indexed.
 *
 * <p>The {@code open} flag is cleared — slot map kept — whenever the
 * player leaves the Orders page: loading a different Bazaar screen
 * ({@link #onNonOrders}) or closing the container while the Orders page was open
 * ({@link #onContainerClosed}).
 */
@Module
public final class RenderedOrdersAPI extends BUListener implements ScreenConstrained {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(RenderedOrdersAPI.class);

    private static final ScreenSnapshotHistory<OrdersSnapshot> SNAPSHOTS = new ScreenSnapshotHistory<>(
            "Bazaar Utils - Screen: Orders",
            "No orders snapshot found for screen id ",
            OrdersSnapshot::screenId,
            RenderedOrdersAPI::buildDebugDump,
            (snapshot, now) -> "\"%s\" · %d slots · %s".formatted(
                    snapshot.title(), snapshot.bySlot().size(), TimeUtil.formatAge(now, snapshot.capturedAtMs())));

    @DebugDump
    public static final DebugDumpProvider DEBUG_DUMP =
            SNAPSHOTS.provider("screen:orders", RenderedOrdersAPI::captureLiveSnapshot);

    public static @NotNull DebugDumpBuilder.RootDump buildLiveDebugDump() {
        return SNAPSHOTS.buildLiveDump(RenderedOrdersAPI::captureLiveSnapshot);
    }

    public static @NotNull DebugDumpBuilder.RootDump buildDebugDumpForScreenId(@Nullable String id) {
        return SNAPSHOTS.buildDumpForScreenId(id, RenderedOrdersAPI::captureLiveSnapshot);
    }

    private static DebugDumpBuilder.RootDump buildDebugDump(String title, OrdersSnapshot snapshot) {
        Map<Integer, Order> bySlot = snapshot.bySlot();
        List<ParsedEntrySnapshot> parsedEntries = snapshot.parsedEntries();
        List<RequestSnapshot> pendingRequests = snapshot.pendingRequests();

        var root = DebugDumpBuilder.root(title);
        root.field("Screen", "[%s] \"%s\"".formatted(snapshot.screenId(), snapshot.title()))
                .field("Captured", TimeUtil.formatTimestampWithAge(snapshot.capturedAtMs()))
                .field("State", "open=%s | profile=%s | generation=%d | slots=%d | parsed=%d | requests=%d".formatted(
                        snapshot.open(),
                        snapshot.profileName() != null ? snapshot.profileName() : "<none>",
                        snapshot.generation(), bySlot.size(), parsedEntries.size(), pendingRequests.size()))
                .list("Rendered Slots", list -> {
                    if (bySlot.isEmpty()) {
                        list.item("none");

                        return;
                    }

                    bySlot.entrySet().stream()
                            .sorted(Map.Entry.comparingByKey(Comparator.naturalOrder()))
                            .forEach(entry -> list.item("slot %d: %s".formatted(entry.getKey(), entry.getValue().describe())));
                })
                .list("Parsed Entries", list -> {
                    if (parsedEntries.isEmpty()) {
                        list.item("none");

                        return;
                    }

                    parsedEntries.stream()
                            .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                            .forEach(entry -> list.item(entry.describe()));
                })
                .list("Pending Requests (at load)", list -> {
                    if (pendingRequests.isEmpty()) {
                        list.item("none");

                        return;
                    }

                    pendingRequests.forEach(request -> list.item(request.describe()));
                });

        return root;
    }

    /**
     * Atomic snapshot of index state. {@code generation} increments monotonically on every
     * content update, inside the state record itself so generation and slot map are always
     * observed consistently together.
     *
     * @param generation monotonically increasing version counter bumped whenever state changes
     * @param open       {@code true} after {@link #update} has stamped confirmed reconciliation data
     * @param bySlot     slot index → order for the currently rendered Orders page
     * @param orders     flat order list that fed {@link #bySlot}; may include off-screen orders
     * @param key        the profile the state was captured under; {@code null} in the zero state
     * @param parsedEntries  lore-parsed entries observed at the last Orders page load, sorted by slot
     * @param pendingRequests in-flight requests pending when the last Orders page loaded
     */
    private record RenderedState(
            long generation,
            boolean open,
            @Nullable String screenId,
            @NotNull String title,
            @NotNull Map<Integer, Order> bySlot,
            @NotNull List<Order> orders,
            @Nullable ProfileKey key,
            @NotNull List<ParsedEntrySnapshot> parsedEntries,
            @NotNull List<RequestSnapshot> pendingRequests
    ) {
        static RenderedState closed() {
            return new RenderedState(0L, false, null, "", Map.of(), List.of(), null, List.of(), List.of());
        }
    }

    /** Codec-serializable view of one {@link ParsedPageOrder} observed on the Orders page. */
    public record ParsedEntrySnapshot(
            int slot,
            @NotNull OrderInfo info,
            @NotNull OrderFill.Confirmed fill,
            int claimableAmount,
            boolean claimableAbbreviated,
            @NotNull OrderAttribution attribution,
            @NotNull OrderStatus observedStatus,
            @NotNull Optional<Long> expiresAt,
            int contributorCount,
            boolean contributorsTruncated
    ) implements Describable {
        public static final Codec<ParsedEntrySnapshot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("slot").forGetter(ParsedEntrySnapshot::slot),
                OrderInfo.CODEC.fieldOf("info").forGetter(ParsedEntrySnapshot::info),
                OrderFill.CONFIRMED_CODEC.fieldOf("fill").forGetter(ParsedEntrySnapshot::fill),
                Codec.INT.fieldOf("claimableAmount").forGetter(ParsedEntrySnapshot::claimableAmount),
                Codec.BOOL.fieldOf("claimableAbbreviated").forGetter(ParsedEntrySnapshot::claimableAbbreviated),
                OrderAttribution.CODEC.fieldOf("attribution").forGetter(ParsedEntrySnapshot::attribution),
                OrderStatus.CODEC.fieldOf("observedStatus").forGetter(ParsedEntrySnapshot::observedStatus),
                Codec.LONG.optionalFieldOf("expiresAt").forGetter(ParsedEntrySnapshot::expiresAt),
                Codec.INT.fieldOf("contributorCount").forGetter(ParsedEntrySnapshot::contributorCount),
                Codec.BOOL.fieldOf("contributorsTruncated").forGetter(ParsedEntrySnapshot::contributorsTruncated)
        ).apply(instance, ParsedEntrySnapshot::new));

        public static @NotNull ParsedEntrySnapshot from(@NotNull ParsedPageOrder entry) {
            Integer slotIndex = entry.item() != null ? entry.item().slotIndex() : null;

            return new ParsedEntrySnapshot(
                    slotIndex != null ? slotIndex : -1,
                    entry.info(),
                    entry.fill(),
                    entry.claimableAmount(),
                    entry.claimableIsTruncated(),
                    entry.attribution(),
                    entry.observedStatus(),
                    entry.expiresAt(),
                    entry.contributors().contributions().size(),
                    entry.contributors().truncated());
        }

        @Override
        public @NotNull String describe() {
            return "slot %d: %s %s %s/%d @ %s | claimable=%d%s | %s | %s | contributors=%d%s".formatted(
                    slot,
                    info.productId(),
                    info.side(),
                    fill.describe(),
                    info.volume(),
                    Describable.formatPrice(info.getPricePerItem()),
                    claimableAmount,
                    claimableAbbreviated ? "~" : "",
                    attribution.describe(),
                    observedStatus.describe(),
                    contributorCount,
                    contributorsTruncated ? "+" : "");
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
            boolean open,
            @Nullable String profileName,
            long generation,
            @NotNull Map<Integer, Order> bySlot,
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
                Codec.BOOL.fieldOf("open").forGetter(OrdersSnapshot::open),
                Codec.STRING.optionalFieldOf("profileName").forGetter(snapshot -> Optional.ofNullable(snapshot.profileName())),
                Codec.LONG.fieldOf("generation").forGetter(OrdersSnapshot::generation),
                BY_SLOT_CODEC.fieldOf("bySlot").forGetter(OrdersSnapshot::bySlot),
                ParsedEntrySnapshot.CODEC.listOf().fieldOf("parsedEntries").forGetter(OrdersSnapshot::parsedEntries),
                RequestSnapshot.CODEC.listOf().fieldOf("pendingRequests").forGetter(OrdersSnapshot::pendingRequests)
        ).apply(instance, (screenId, title, capturedAtMs, open, profileName, generation, bySlot, parsedEntries, pendingRequests) ->
                new OrdersSnapshot(screenId, title, capturedAtMs, open, profileName.orElse(null), generation, bySlot, parsedEntries, pendingRequests)));

        public OrdersSnapshot {
            bySlot = Map.copyOf(bySlot);
            parsedEntries = List.copyOf(parsedEntries);
            pendingRequests = List.copyOf(pendingRequests);
        }
    }

    private static final AtomicReference<RenderedState> STATE = new AtomicReference<>(RenderedState.closed());

    /** Captures a point-in-time snapshot of the current rendered orders state. */
    public static @NotNull OrdersSnapshot captureLiveSnapshot() {
        RenderedState current = STATE.get();
        return new OrdersSnapshot(
                Objects.requireNonNullElse(current.screenId(), "none"),
                current.title(),
                System.currentTimeMillis(),
                current.open(),
                current.key() != null ? current.key().profileName() : null,
                current.generation(),
                current.bySlot(),
                current.parsedEntries(),
                current.pendingRequests());
    }

    /** Returns an immutable newest-to-oldest list of captured Orders screen snapshots. */
    public static @NotNull List<OrdersSnapshot> recentSnapshots() {
        return SNAPSHOTS.recent();
    }

    /** Bumped atomically every time the slot → order mapping changes. */
    public static long generation() {
        return STATE.get().generation();
    }

    /** Returns {@code true} while the Orders page reconciliation layout is currently open. */
    public static boolean isOpen() {
        return STATE.get().open();
    }

    /** Returns the unmodifiable slot → order map for the current or most recently rendered Orders page. */
    public static @NotNull Map<Integer, Order> bySlot() {
        return STATE.get().bySlot();
    }

    /**
     * Stamps the confirmed per-slot layout from one Orders page reconciliation and marks
     * the index open. Always writes; never guarded against the current state. Also records the
     * lore-parsed entries and pending requests observed at page load into the snapshot history
     * under {@code screenId}.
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
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(screenId, "screenId");
        String cleanTitle = Util.stripFormatCodes(Objects.requireNonNullElse(title, ""));
        Map<Integer, Order> slotCopy = Map.copyOf(onScreenBySlot);
        List<Order> orderCopy = List.copyOf(orders);
        List<ParsedEntrySnapshot> parsedCopy = parsedEntries.stream()
                .sorted(Comparator.comparingInt(ParsedEntrySnapshot::slot))
                .toList();
        List<RequestSnapshot> requestCopy = List.copyOf(pendingRequests);

        RenderedState next = STATE.updateAndGet(current ->
                new RenderedState(current.generation() + 1L, true, screenId, cleanTitle, slotCopy, orderCopy, key, parsedCopy, requestCopy));

        SNAPSHOTS.record(new OrdersSnapshot(
                screenId,
                cleanTitle,
                System.currentTimeMillis(),
                next.open(),
                key.profileName(),
                next.generation(),
                next.bySlot(),
                next.parsedEntries(),
                next.pendingRequests()));

        LOG.debug("{} slots confirmed ({} parsed, {} pending requests)",
                slotCopy.size(), parsedCopy.size(), requestCopy.size());
    }

    /**
     * Rebuilds the slot map from {@code orders}, retaining only actionable orders with a visible
     * slot position. A no-op while the index is open — {@link #update} has already stamped
     * authoritative reconciliation data for this tick and rebuilding from storage would
     * regress it.
     */
    public static void refresh(List<Order> orders, ProfileKey key) {
        List<Order> orderCopy = List.copyOf(orders);
        Map<Integer, Order> bySlot = indexVisible(orderCopy);

        STATE.updateAndGet(current -> {
            if (current.open()) return current;

            return new RenderedState(current.generation() + 1L, false, current.screenId(), current.title(), bySlot, orderCopy, key,
                    current.parsedEntries(), current.pendingRequests());
        });
    }

    /**
     * Unconditionally clears {@code open} and rebuilds the slot map for {@code key}.
     * Used on profile switches so switching away while the Orders screen was open never
     * leaves the outgoing profile's orders indexed.
     */
    public static void forceRefresh(List<Order> orders, ProfileKey key) {
        List<Order> orderCopy = List.copyOf(orders);
        Map<Integer, Order> bySlot = indexVisible(orderCopy);

        STATE.updateAndGet(current -> new RenderedState(current.generation() + 1L, false, null, "", bySlot, orderCopy, key,
                List.of(), List.of()));
    }

    private static Map<Integer, Order> indexVisible(List<Order> orders) {
        return orders.stream()
                .filter(Order::isActionable)
                .filter(order -> order.slotPosition().isVisible())
                .collect(Collectors.toUnmodifiableMap(
                        order -> order.slotPosition().indexIfVisible().getAsInt(),
                        order -> order,
                        (existing, replacement) -> {
                            PlayerChat.error(
                                    LOG,
                                    "rendered-orders-slot-collision",
                                    "Duplicate Orders screen slot collision detected",
                                    ErrorReport.create()
                                            .field("existing", existing)
                                            .field("replacement", replacement)
                                            .attach("screen:orders", "resolution"));

                            return replacement;
                        }
                ));
    }

    /** Returns the order anchored at {@code slot}, or empty if no order occupies it. */
    public static Optional<Order> get(int slot) {
        return Optional.ofNullable(STATE.get().bySlot().get(slot));
    }

    /** Flat list of orders that fed the current slot map. Empty in the zero state. */
    public static List<Order> orders() {
        return STATE.get().orders();
    }

    /** The profile key the current state was captured under. */
    public static Optional<ProfileKey> key() {
        return Optional.ofNullable(STATE.get().key());
    }

    private static final ScreenMatcher<BazaarScreenType> SCREENS = BazaarScreenMatcher.any().except(BazaarScreenType.ORDERS_PAGE);

    @Override
    public ScreenMatcher<BazaarScreenType> screenConstraints() {
        return SCREENS;
    }

    /** Clears the {@code open} flag and returns whether it was previously {@code true}. */
    private boolean clearOpen() {
        RenderedState previous = STATE.getAndUpdate(current ->
                current.open()
                        ? new RenderedState(current.generation(), false, current.screenId(), current.title(), current.bySlot(), current.orders(), current.key(),
                        current.parsedEntries(), current.pendingRequests())
                        : current);

        return previous.open();
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    @OnlyBazaarScreen(useConstraintsInterface = true)
    private void onNonOrders(ContainerLoadedEvent ignored) {
        if (!clearOpen()) return;

        ProfileKey.current().ifPresent(key -> refresh(UserOrdersStorage.orders(key), key));
    }

    @Subscription(priority = Priority.HIGH)
    @OnlyOnSkyBlock
    private void onContainerClosed(ContainerCloseEvent ignored) {
        if (!clearOpen()) return;

        ProfileKey.current().ifPresent(key -> refresh(UserOrdersStorage.orders(key), key));
    }
}
