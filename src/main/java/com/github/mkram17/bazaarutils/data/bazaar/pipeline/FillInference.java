package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.book.ProductData;
import com.github.mkram17.bazaarutils.data.bazaar.pipeline.BookMutation.AttributedFills.Attribution;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.utils.Describable;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import org.jetbrains.annotations.NotNull;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Deduces fill progress for tracked orders from how a product's book moved, and
 * commits whatever it deduces across however many profiles are actually affected.
 *
 * <p>{@link #settle} takes a batch of {@link BookMutation.MutationOutcome}s — one book
 * mutation tick can cover many products — and unions every known profile's orders
 * before grouping by price, so two different profiles resting at the same price on
 * the same product are still checked for exclusive occupancy together, not
 * separately. Results are split back out by owning profile only at the final write.
 *
 * <p>{@link #applyAndSettle} additionally performs one profile's own storage write
 * first, then runs the same settlement pass — for a caller that both needs to commit
 * its own change and wants whatever fill inference that change reveals to reach every
 * other known position too.
 */
public final class FillInference {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FillInference.class);

    public record Result(
            @NotNull Set<String> changedProducts,
            @NotNull Map<ProfileKey, List<Order>> committedByProfile,
            @NotNull List<UserOrderEvent> events
    ) {

        public static @NotNull Result empty() {
            return new Result(Set.of(), Map.of(), List.of());
        }

        /** {@code key}'s post-write list from this pass, or {@code fallback} if this pass didn't touch {@code key}. */
        public @NotNull List<Order> ordersOrElse(@NotNull ProfileKey key, @NotNull List<Order> fallback) {
            return committedByProfile.getOrDefault(key, fallback);
        }

        public void postEvents() {
            events.forEach(event -> event.post(BazaarUtils.EVENT_BUS));
        }
    }

    public record ApplyResult(@NotNull List<Order> primaryOrders, @NotNull Result settled) {
        public @NotNull List<Order> finalOrders(@NotNull ProfileKey key) {
            return settled.ordersOrElse(key, primaryOrders);
        }
    }

    private record InferredFill(@NotNull Order before, int delta, @NotNull String branch) {}

    private FillInference() {}

    /**
     * Infers fill progress from {@code outcomes} across every known profile's tracked
     * orders, persists whatever's found, and returns which products actually changed.
     */
    public static @NotNull Result settle(
            @NotNull Collection<BookMutation.MutationOutcome> outcomes,
            @NotNull BazaarDataOrigin origin, @NotNull Eligibility eligibility) {
        if (outcomes.isEmpty()) return Result.empty();

        var allKnown = UserOrdersStorage.allKnown();
        if (allKnown.isEmpty()) return Result.empty();

        List<Order> union = allKnown.values().stream().flatMap(List::stream).toList();
        if (union.isEmpty()) return Result.empty();

        ImmutableListMultimap<String, Order> ordersByProduct = Multimaps.index(union, Order::productId);

        // Fold outcomes by productId and skip any product with no tracked orders (avoids O(1500 × orders) scans).
        Map<String, BookMutation.MutationOutcome> outcomesByProduct = new LinkedHashMap<>();
        for (var outcome : outcomes) {
            var book = outcome.book();
            if (book == null) continue;

            String productId = book.getProductId();
            if (!ordersByProduct.containsKey(productId)) continue;

            outcomesByProduct.merge(productId, outcome, BookMutation.MutationOutcome::merge);
        }
        if (outcomesByProduct.isEmpty()) return Result.empty();

        Map<UUID, ProfileKey> ownerOf = new HashMap<>();
        allKnown.forEach((profile, orders) -> {
            for (Order order : orders) {
                ownerOf.putIfAbsent(order.id(), profile);
            }
        });

        var allInferences = new ArrayList<InferredFill>();
        for (var entry : outcomesByProduct.entrySet()) {
            allInferences.addAll(inferProduct(ordersByProduct.get(entry.getKey()), eligibility, entry.getValue(), origin));
        }
        if (allInferences.isEmpty()) return Result.empty();

        ImmutableListMultimap<ProfileKey, InferredFill> byOwner =
                Multimaps.index(allInferences, inf -> ownerOf.get(inf.before().id()));

        var committed = new HashMap<ProfileKey, List<Order>>();
        var changedProducts = new LinkedHashSet<String>();
        var emittedEvents = new ArrayList<UserOrderEvent>();
        byOwner.asMap().forEach((owner, inferences) ->
                persist(owner, List.copyOf(inferences), origin, changedProducts, emittedEvents)
                        .ifPresent(list -> committed.put(owner, list)));

        return new Result(Set.copyOf(changedProducts), Map.copyOf(committed), List.copyOf(emittedEvents));
    }

    /**
     * Applies {@code operation} to {@code key}'s storage, then infers and persists
     * fill progress from {@code outcomes} across every known profile. Returns both
     * {@code key}'s direct primary write and the settlement {@link Result}.
     */
    public static @NotNull ApplyResult applyAndSettle(
            @NotNull ProfileKey key, @NotNull Collection<BookMutation.MutationOutcome> outcomes,
            @NotNull BazaarDataOrigin.UserPositionEvent origin, @NotNull UserOrdersStorage.StorageOp operation) {
        List<Order> primary = UserOrdersStorage.apply(key, operation);
        return new ApplyResult(primary, settle(outcomes, origin, Eligibility.ALWAYS));
    }

    /**
     * Extra, caller-supplied filtering on top of the fixed rules every inference pass
     * already applies (matching product, open, known price, not yet expired, not updated
     * after this observation). {@link #ALWAYS} imposes nothing further.
     */
    @FunctionalInterface
    public interface Eligibility {
        boolean accepts(@NotNull Order order, @NotNull BookMutation.MutationOutcome outcome);

        /** Accepts every order the fixed rules already let through. */
        Eligibility ALWAYS = (_, _) -> true;

        Eligibility SESSION = (order, outcome) -> eligibleOrder(order, outcome, TimeUtil.getModInitEpochMs());

        /**
         * Eligible when the read has standing over the order's price and the mod has
         * tracked the order continuously: touched this session, or its level proven gone
         * outright. The market moves while the mod is off, so a level resting at a resumed
         * order's price may not be the level the order sat in; the original may have
         * emptied and a new one been placed at the same price. Diffing against it would
         * credit that level's volume to this order. A vanished level has no such
         * ambiguity: nothing rests there, whatever happened in between.
         */
        private static boolean eligibleOrder(Order order, BookMutation.MutationOutcome outcome, long sessionStart) {
            if (!order.hasKnownPrice()) return false;

            var group = PriceGroup.of(order);
            if (!outcome.covers(group)) return false;
            if (order.placedAt() >= sessionStart || order.lastUpdatedAt() >= sessionStart) return true;

            return outcome.observe(group) instanceof BookMutation.MutationOutcome.LevelObservation.ProvenAbsent;
        }
    }

    // ── Inference ────────────────────────────────────────────────────────────

    private static List<InferredFill> inferProduct(
            @NotNull List<Order> productOrders, @NotNull Eligibility eligibility,
            @NotNull BookMutation.MutationOutcome outcome, @NotNull BazaarDataOrigin origin) {
        var data = outcome.book();
        if (data == null) {
            LOG.debug("Fill inference skipped — mutation outcome carries no registered book");

            return List.of();
        }

        var eligible = eligibleOrders(productOrders, data, origin, eligibility, outcome);

        if (eligible.isEmpty()) {
            if (!productOrders.isEmpty()) {
                LOG.trace("Fill inference skipped for {} — every candidate order filtered out before grouping",
                        data.getProductId());
            }

            return List.of();
        }

        ImmutableListMultimap<PriceGroup, Order> grouped = Multimaps.index(eligible, PriceGroup::of);

        var result = new ArrayList<InferredFill>();
        for (var entry : grouped.asMap().entrySet()) {
            result.addAll(inferLevel(entry.getKey(), List.copyOf(entry.getValue()), outcome));
        }

        return List.copyOf(result);
    }

    private static List<Order> eligibleOrders(
            @NotNull List<Order> productOrders, @NotNull ProductData data,
            @NotNull BazaarDataOrigin origin, @NotNull Eligibility eligibility,
            @NotNull BookMutation.MutationOutcome outcome) {
        return productOrders.stream()
                .filter(order -> order.productId().equals(data.getProductId()))
                .filter(Order::isOpen)
                .filter(Order::hasKnownPrice)
                .filter(order -> order.effectiveExpiresAt() > origin.timestamp())
                // An order written after this observation cannot be evidenced by it —
                // whatever the book shows, it predates what we already know.
                .filter(order -> order.lastUpdatedAt() <= origin.timestamp())
                .filter(order -> eligibility.accepts(order, outcome))
                .toList();
    }

    private static List<InferredFill> inferLevel(
            @NotNull PriceGroup group, @NotNull List<Order> orders,
            @NotNull BookMutation.MutationOutcome outcome) {
        var sorted = orders.stream().sorted(Order.byFillPriority(group.type())).toList();
        var attribution = outcome.attributed().at(group);

        return outcome.observe(group).fold(
                level -> inferVolumeDelta(group, sorted, level, attribution),
                () -> inferVanished(group, sorted, attribution),
                () -> {
                    Order sample = sorted.getFirst();
                    LOG.debug("{} {} has no entry @ {} ({} order(s)), read lacks standing to call it absent",
                            sample.productId(), sample.side(),
                            Describable.price(group.price()), sorted.size());

                    return List.of();
                });
    }

    private static List<InferredFill> inferVanished(
            @NotNull PriceGroup group, @NotNull List<Order> sorted, @NotNull Attribution attribution) {
        Order sample = sorted.getFirst();
        long totalRemaining = sorted.stream().mapToLong(Order::unfilledAmount).sum();
        if (totalRemaining <= 0) {
            LOG.debug("{} {} level vanished @ {} ({} order(s)) with no shortfall (Δ{} attributed this batch)",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()), sorted.size(), attribution.volume());

            return List.of();
        }

        LOG.debug("Inferred fill: {} {} level vanished @ {}, {} order(s), Δ{}",
                sample.productId(), sample.side(),
                Describable.price(group.price()), sorted.size(), totalRemaining);

        return allocateFifo(sorted, totalRemaining, attribution, "level-vanished");
    }

    /**
     * A price group whose level still exists. Requires {@code expected} to cover
     * {@code level}'s occupancy under {@link PriceLevel#ownershipBasis()} — since
     * extra external volume or orders mean we cannot tell whose volume moved.
     * Because storage already reflects any direct fill attribution committed earlier
     * in this batch, {@code expected.minVolume() - level.totalVolume()} is the
     * guaranteed lower-bound shortfall to distribute via {@link #allocateFifo} —
     * symmetric with {@link PriceLevel.Occupancy#covers} ({@code expected.maxVolume() >= level.totalVolume()}),
     * preventing phantom fill inference while an exact book level sits inside a truncated order's rounding band.
     */
    private static List<InferredFill> inferVolumeDelta(
            @NotNull PriceGroup group, @NotNull List<Order> sorted, @NotNull PriceLevel<?> level,
            @NotNull Attribution attribution) {
        Order sample = sorted.getFirst();
        var expected = PriceLevel.Occupancy.foldMap(sorted, Order::occupancy);
        if (!level.isExclusivelyOccupiedBy(expected)) {
            LOG.debug("{} {} skipped @ {} — market=({}) vs expected=({}) (basis={}, not exclusive)",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()),
                    level.occupancy(), expected, PriceLevel.ownershipBasis());

            return List.of();
        }

        long totalDelta = expected.minVolume() - level.totalVolume();
        if (totalDelta <= 0) {
            LOG.trace("{} {} no shortfall @ {} ({} order(s), expectedMin={} level={} attributed={})",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()),
                    sorted.size(), expected.minVolume(), level.totalVolume(), attribution.volume());

            return List.of();
        }

        LOG.debug("Inferred fill: {} {} level delta @ {}, {} order(s), Δ{} (Δ{} attributed this batch)",
                sample.productId(), sample.side(),
                Describable.price(group.price()), sorted.size(), totalDelta, attribution.volume());

        return allocateFifo(sorted, totalDelta, attribution, "level-delta");
    }

    /**
     * Distributes {@code totalDelta} across {@code sortedByQueue} in order, capping
     * each order at its own remaining capacity.
     *
     * <p>Orders {@code attribution} doesn't include are filled first, in full, before any
     * leftover falls to one it does — so any unattributed shortfall belongs on a sibling
     * before it belongs back on an order this same batch already touched directly.
     */
    private static List<InferredFill> allocateFifo(
            @NotNull List<Order> sortedByQueue, long totalDelta,
            @NotNull Attribution attribution, @NotNull String baseBranch) {
        var results = new ArrayList<InferredFill>();

        // Unattributed orders first, in full; ones already attributed only for whatever's left over.
        Map<Boolean, List<Order>> passes = sortedByQueue.stream()
                .collect(Collectors.partitioningBy(order -> attribution.test(order.id())));

        long remaining = totalDelta;
        for (boolean attributed : new boolean[] { false, true }) {
            String branch = attributed ? baseBranch + ":attributed-residual" : baseBranch;
            for (Order order : passes.get(attributed)) {
                if (remaining <= 0) break;

                int canFill = order.unfilledAmount();
                int delta = (int) Math.min(remaining, canFill);
                if (delta <= 0) continue;

                results.add(new InferredFill(order, delta, branch));
                remaining -= delta;
            }
        }

        return results;
    }

    // ── Persistence ──────────────────────────────────────────────────────────

    /**
     * Applies every inferred fill delta for {@code key} relative to the live {@code current}
     * order inside one atomic storage op (preventing stale-snapshot overwrites when synchronous
     * {@link com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent} listeners mutate
     * another profile mid-pass), followed by a full reindex.
     */
    private static Optional<List<Order>> persist(
            @NotNull ProfileKey key,
            @NotNull List<InferredFill> inferences,
            @NotNull BazaarDataOrigin origin,
            @NotNull Set<String> changedProducts,
            @NotNull List<UserOrderEvent> emittedEvents) {
        if (inferences.isEmpty()) return Optional.empty();

        Map<UUID, InferredFill> byId = Maps.uniqueIndex(inferences, inf -> inf.before().id());
        Map<UUID, Order> liveBefore = new HashMap<>();

        UserOrdersStorage.StorageOp operation = current -> current.stream()
                .map(order -> {
                    InferredFill inf = byId.get(order.id());
                    if (inf == null || !order.isOpen()) return order;

                    int targetFilled = Math.min(order.originalAmount(), inf.before().filledAmount() + inf.delta());
                    int liveDelta = targetFilled - order.filledAmount();
                    if (liveDelta <= 0) return order;

                    liveBefore.put(order.id(), order);
                    return order.withEstimatedFill(liveDelta, origin);
                })
                .collect(Collectors.toCollection(ArrayList::new));

        LOG.debug("Applying Δ{} inferred fills [{}]", byId.size(), key);

        var result = UserOrdersStorage.apply(key, operation.then(UserOrdersStorage.StorageOp.reindex()));
        if (liveBefore.isEmpty()) return Optional.empty();

        result.stream().filter(order -> liveBefore.containsKey(order.id())).forEach(after -> {
            Order before = liveBefore.get(after.id());
            InferredFill inf = byId.get(after.id());
            int delta = after.filledAmount() - before.filledAmount();
            String status = after.isFilled() ? "fully filled" : "partially filled";

            changedProducts.add(after.productId());
            emittedEvents.addAll(OrderDelta.eventsFor(before, after, key));

            LOG.debug("Fill advanced for {} {} ({} → {}, Δ{}, {}): {}",
                    after.productId(), after.side(),
                    before.fill(), after.fill(), delta, status, after);

            OrderResolutionAudit.record(
                    key,
                    FillInference.class,
                    "Inferred fill +%dx".formatted(delta),
                    inf.branch() + "(" + origin.sourceLabel() + ")",
                    after);
        });

        return Optional.of(result);
    }
}