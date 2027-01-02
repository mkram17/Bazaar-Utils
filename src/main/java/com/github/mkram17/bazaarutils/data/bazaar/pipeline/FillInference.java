package com.github.mkram17.bazaarutils.data.bazaar.pipeline;

import com.github.mkram17.bazaarutils.BazaarUtils;
import com.github.mkram17.bazaarutils.core.Describable;
import com.github.mkram17.bazaarutils.data.bazaar.BazaarDataOrigin;
import com.github.mkram17.bazaarutils.data.bazaar.book.PriceLevel;
import com.github.mkram17.bazaarutils.data.bazaar.query.ProductBook;
import com.github.mkram17.bazaarutils.data.stored.ProfileKey;
import com.github.mkram17.bazaarutils.data.stored.UserOrdersStorage;
import com.github.mkram17.bazaarutils.events.bazaar.UserOrderEvent;
import com.github.mkram17.bazaarutils.utils.TimeUtil;
import com.github.mkram17.bazaarutils.utils.bazaar.market.order.Order;
import com.github.mkram17.bazaarutils.utils.logging.BazaarUtilsLogger;

import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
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
@NullMarked
public final class FillInference {
    private static final BazaarUtilsLogger LOG = BazaarUtilsLogger.of(FillInference.class);

    private FillInference() {}

    public record Result(
            Set<String> changedProducts,
            Map<ProfileKey, List<Order>> committedByProfile,
            List<UserOrderEvent> events,
            OrderResolutionAudit.Batch auditBatch
    ) {
        public static Result empty() {
            return new Result(Set.of(), Map.of(), List.of(), OrderResolutionAudit.newBatch());
        }

        /** {@code key}'s post-write list from this pass, or {@code fallback} if this pass didn't touch {@code key}. */
        public List<Order> ordersOrElse(ProfileKey key, List<Order> fallback) {
            return committedByProfile.getOrDefault(key, fallback);
        }

        /** Flushes any deferred inferred audit entries, then posts the inferred {@link UserOrderEvent}s. */
        public void postEvents() {
            auditBatch.flush();
            events.forEach(event -> event.post(BazaarUtils.EVENT_BUS));
        }
    }

    public record ApplyResult(List<Order> primaryOrders, Result settled) {
        public List<Order> finalOrders(ProfileKey key) {
            return settled.ordersOrElse(key, primaryOrders);
        }
    }

    private record InferredFill(Order before, int delta, String branch) {}

    /**
     * Infers fill progress from {@code outcomes} across every known profile's tracked
     * orders, persists whatever's found, and returns which products actually changed.
     */
    public static Result settle(
            Collection<BookMutation.MutationOutcome> outcomes,
            BazaarDataOrigin origin,
            Eligibility eligibility
    ) {
        return settle(outcomes, origin, eligibility, null);
    }

    private static Result settle(
            Collection<BookMutation.MutationOutcome> outcomes,
            BazaarDataOrigin origin,
            Eligibility eligibility,
            OrderResolutionAudit.@Nullable Batch deferredAudit
    ) {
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

            String productId = book.productId();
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
            allInferences.addAll(inferProduct(ordersByProduct.get(entry.getKey()), entry.getValue(), origin, eligibility));
        }

        if (allInferences.isEmpty()) return Result.empty();

        ImmutableListMultimap<ProfileKey, InferredFill> byOwner =
                Multimaps.index(allInferences, inf -> ownerOf.get(inf.before().id()));

        var committed = new HashMap<ProfileKey, List<Order>>();
        var changedProducts = new LinkedHashSet<String>();
        var emittedEvents = new ArrayList<UserOrderEvent>();
        byOwner.asMap().forEach((owner, inferences) ->
                persist(owner, List.copyOf(inferences), origin, changedProducts, emittedEvents, deferredAudit)
                        .ifPresent(list -> committed.put(owner, list)));

        return new Result(
                Set.copyOf(changedProducts),
                Map.copyOf(committed),
                List.copyOf(emittedEvents),
                deferredAudit != null ? deferredAudit : OrderResolutionAudit.newBatch());
    }

    /**
     * Applies {@code operation} to {@code key}'s storage, then infers and persists
     * fill progress from {@code outcomes} across every known profile. Returns both
     * {@code key}'s direct primary write and the settlement {@link Result}.
     */
    public static ApplyResult applyAndSettle(
            ProfileKey key,
            Collection<BookMutation.MutationOutcome> outcomes,
            BazaarDataOrigin.UserPositionEvent origin,
            UserOrdersStorage.StorageOp operation
    ) {
        List<Order> primary = UserOrdersStorage.apply(key, operation);
        OrderResolutionAudit.Batch auditBatch = OrderResolutionAudit.newBatch();

        return new ApplyResult(primary, settle(outcomes, origin, Eligibility.SESSION, auditBatch));
    }

    /**
     * Authoritative gate deciding which tracked orders may participate in a fill-inference
     * pass for a given {@link ProductBook}, {@link BookMutation.MutationOutcome}, and
     * {@link BazaarDataOrigin}.
     */
    @FunctionalInterface
    public interface Eligibility {
        boolean accepts(
                Order order,
                ProductBook book,
                BookMutation.MutationOutcome outcome,
                BazaarDataOrigin origin);

        default List<Order> filter(
                List<Order> productOrders,
                ProductBook book,
                BookMutation.MutationOutcome outcome,
                BazaarDataOrigin origin) {
            return productOrders.stream()
                    .filter(order -> accepts(order, book, outcome, origin))
                    .toList();
        }

        Eligibility SESSION = (order, book, outcome, origin) ->
                eligibleOrder(order, book, outcome, origin, TimeUtil.getModInitEpochMs());

        static Eligibility forSession(long sessionStart) {
            return (order, book, outcome, origin) ->
                    eligibleOrder(order, book, outcome, origin, sessionStart);
        }

        /**
         * Eligible when the order belongs to {@code book}, is open with a known price,
         * unexpired, predates this observation (with each {@link BazaarDataOrigin.Snapshot}'s
         * {@link BazaarDataOrigin.Snapshot#graceMs()} absorbing publication/cache lag),
         * lies within {@code outcome}'s affected scope, and has session continuity
         * (touched this session, or its level proven gone outright).
         */
        private static boolean eligibleOrder(
                Order order,
                ProductBook book,
                BookMutation.MutationOutcome outcome,
                BazaarDataOrigin origin,
                long sessionStart) {
            if (!order.productId().equals(book.productId())) return false;
            if (!order.isOpen() || !order.hasKnownPrice()) return false;
            if (order.effectiveExpiresAt() <= origin.timestamp()) return false;

            long cutoff = origin instanceof BazaarDataOrigin.Snapshot snapshot
                    ? origin.timestamp() - snapshot.graceMs()
                    : origin.timestamp();
            if (order.lastUpdatedAt() > cutoff) return false;

            var group = PriceGroup.of(order);
            if (!outcome.affects(group)) return false;
            if (order.placedAt() >= sessionStart || order.lastUpdatedAt() >= sessionStart) return true;

            return outcome.observe(group) instanceof BookMutation.MutationOutcome.LevelObservation.ProvenAbsent;
        }
    }

    // ── Inference ────────────────────────────────────────────────────────────

    private static List<InferredFill> inferProduct(
            List<Order> productOrders,
            BookMutation.MutationOutcome outcome,
            BazaarDataOrigin origin,
            Eligibility eligibility
    ) {
        var book = outcome.book();
        if (book == null) {
            LOG.debug("Fill inference skipped — mutation outcome carries no registered book");

            return List.of();
        }

        var eligible = eligibility.filter(productOrders, book, outcome, origin);
        if (eligible.isEmpty()) {
            if (!productOrders.isEmpty()) {
                LOG.trace("Fill inference skipped for {} — every candidate order filtered out before grouping",
                        book.productId());
            }

            return List.of();
        }

        ImmutableListMultimap<PriceGroup, Order> grouped = Multimaps.index(eligible, PriceGroup::of);

        var result = new ArrayList<InferredFill>();
        for (var entry : grouped.asMap().entrySet()) {
            result.addAll(inferLevel(entry.getKey(), List.copyOf(entry.getValue()), outcome, origin));
        }

        return List.copyOf(result);
    }

    private static List<InferredFill> inferLevel(
            PriceGroup group,
            List<Order> orders,
            BookMutation.MutationOutcome outcome,
            BazaarDataOrigin origin
    ) {
        var sorted = orders.stream().sorted(Order.byFillPriority(group.type())).toList();
        var attributed = outcome.attributedAt(group);

        return switch (outcome.observe(group)) {
            case BookMutation.MutationOutcome.LevelObservation.Present(var level) -> {
                if (!origin.outranks(level.origin())) {
                    Order sample = sorted.getFirst();
                    LOG.trace("{} {} skipped @ {} — {} lacks standing over prevailing {}",
                            sample.productId(), sample.side(), Describable.price(group.price()),
                            origin.sourceLabel(), level.origin().sourceLabel());
                    yield List.of();
                }

                yield inferVolumeDelta(group, sorted, level, attributed);
            }
            case BookMutation.MutationOutcome.LevelObservation.ProvenAbsent _ -> inferVanished(group, sorted, attributed);
            case BookMutation.MutationOutcome.LevelObservation.Unknown _ -> {
                Order sample = sorted.getFirst();
                LOG.debug("{} {} has no entry @ {} ({} order(s)), read lacks standing to call it absent",
                        sample.productId(), sample.side(),
                        Describable.price(group.price()), sorted.size());

                yield List.of();
            }
        };
    }

    private static List<InferredFill> inferVanished(
            PriceGroup group, List<Order> sorted, Set<UUID> attributed) {
        Order sample = sorted.getFirst();
        long totalRemaining = sorted.stream().mapToLong(Order::unfilledAmount).sum();
        if (totalRemaining <= 0) {
            LOG.debug("{} {} level vanished @ {} ({} order(s)) with no shortfall",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()), sorted.size());

            return List.of();
        }

        LOG.debug("Inferred fill: {} {} level vanished @ {}, {} order(s), Δ{}",
                sample.productId(), sample.side(),
                Describable.price(group.price()), sorted.size(), totalRemaining);

        return allocateFifo(sorted, totalRemaining, attributed, "level-vanished");
    }

    /**
     * A price group whose level still exists. Requires {@code expected} to cover
     * {@code level}'s occupancy under {@link PriceLevel#ownershipBasis()} — since
     * extra external volume or orders mean we cannot tell whose volume moved.
     * Uses {@code expected.minVolume() > level.totalVolume()} as the trust-band gate
     * — symmetric with {@link PriceLevel.Occupancy#covers} ({@code expected.maxVolume() >= level.totalVolume()}) —
     * so an exact book level sitting inside a truncated order's rounding band never triggers
     * phantom inference. Once strictly below {@code expected.minVolume()}, distributes the
     * full nominal shortfall {@code expected.totalVolume() - level.totalVolume()} via
     * {@link #allocateFifo} so predicted fills reconcile directly to {@code level.totalVolume()}
     * without leaving a truncation-slack overhang.
     */
    private static List<InferredFill> inferVolumeDelta(
            PriceGroup group,
            List<Order> sorted,
            PriceLevel<?> level,
            Set<UUID> attributed
    ) {
        Order sample = sorted.getFirst();
        var expected = PriceLevel.Occupancy.foldMap(sorted, Order::occupancy);
        if (!level.isExclusivelyOccupiedBy(expected)) {
            LOG.debug("{} {} skipped @ {} — market=({}) vs expected=({}) (basis={}, not exclusive)",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()),
                    level.occupancy(), expected, PriceLevel.ownershipBasis());

            return List.of();
        }

        if (expected.minVolume() <= level.totalVolume()) {
            LOG.trace("{} {} no shortfall @ {} ({} order(s), expectedMin={} level={})",
                    sample.productId(), sample.side(),
                    Describable.price(group.price()),
                    sorted.size(), expected.minVolume(), level.totalVolume());

            return List.of();
        }

        long totalDelta = expected.totalVolume() - level.totalVolume();
        LOG.debug("Inferred fill: {} {} level delta @ {}, {} order(s), Δ{}",
                sample.productId(), sample.side(),
                Describable.price(group.price()), sorted.size(), totalDelta);

        return allocateFifo(sorted, totalDelta, attributed, "level-delta");
    }

    /**
     * Distributes {@code totalDelta} across {@code sortedByQueue} in order, capping
     * each order at its own remaining capacity.
     *
     * <p>Orders {@code attributed} doesn't include are filled first, in full, before any
     * leftover falls to one it does — so any unattributed shortfall belongs on a sibling
     * before it belongs back on an order this same batch already touched directly.
     */
    private static List<InferredFill> allocateFifo(
            List<Order> sortedByQueue,
            long totalDelta,
            Set<UUID> attributed,
            String baseBranch
    ) {
        var results = new ArrayList<InferredFill>();

        // Unattributed orders first, in full; ones already attributed only for whatever's left over.
        Map<Boolean, List<Order>> passes = sortedByQueue.stream()
                .collect(Collectors.partitioningBy(order -> attributed.contains(order.id())));

        long remaining = totalDelta;
        for (boolean isAttributed : new boolean[] { false, true }) {
            String branch = isAttributed ? baseBranch + ":attributed-residual" : baseBranch;
            for (Order order : passes.get(isAttributed)) {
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
            ProfileKey key,
            List<InferredFill> inferences,
            BazaarDataOrigin origin,
            Set<String> changedProducts,
            List<UserOrderEvent> emittedEvents,
            OrderResolutionAudit.@Nullable Batch deferredAudit) {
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
                    before.progress().describe(), after.progress().describe(), delta, status, after);

            String summary = "Inferred fill +%dx".formatted(delta);
            String branch = inf != null ? inf.branch() : "unknown";
            String path = branch + "(" + origin.sourceLabel() + ")";
            if (deferredAudit != null) {
                deferredAudit.record(key, FillInference.class, summary, path, after);
            } else {
                OrderResolutionAudit.record(key, FillInference.class, summary, path, after);
            }
        });

        return Optional.of(result);
    }
}
