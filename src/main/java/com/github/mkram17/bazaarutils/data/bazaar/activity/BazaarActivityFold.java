package com.github.mkram17.bazaarutils.data.bazaar.activity;

import org.jspecify.annotations.NullMarked;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;
import java.util.stream.Collector;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A reusable, composable, single-pass reduction over {@link BazaarActivityRecord}s backed by a
 * {@link Collector}.
 *
 * <p>Every combinator ({@link #filtering}, {@link #ofType}, {@link #teeing}, {@link #groupingBy},
 * {@link #andThen}) preserves single-pass evaluation with zero intermediate {@link List}
 * materialization. Declare instances as {@code static final} constants and pass them to
 * {@code BazaarActivityStorage#fold} or {@code BazaarActivityStorage#foldToday}.
 */
@NullMarked
public final class BazaarActivityFold<R> {
    private final Collector<BazaarActivityRecord, ?, R> collector;

    private BazaarActivityFold(Collector<BazaarActivityRecord, ?, R> collector) {
        this.collector = collector;
    }

    // ── Execution & interop ───────────────────────────────────────────────────

    public R apply(Stream<BazaarActivityRecord> records) {
        return records.collect(collector);
    }

    public R apply(Collection<BazaarActivityRecord> records) {
        return records.stream().collect(collector);
    }

    public Collector<BazaarActivityRecord, ?, R> asCollector() {
        return collector;
    }

    // ── Primitives ────────────────────────────────────────────────────────────

    public static <R> BazaarActivityFold<R> of(Collector<BazaarActivityRecord, ?, R> collector) {
        return new BazaarActivityFold<>(collector);
    }

    public static BazaarActivityFold<Long> counting() {
        return of(Collectors.counting());
    }

    public static BazaarActivityFold<Double> summingDouble(
            ToDoubleFunction<? super BazaarActivityRecord> mapper
    ) {
        return of(Collectors.summingDouble(mapper));
    }

    public static BazaarActivityFold<Long> summingLong(
            ToLongFunction<? super BazaarActivityRecord> mapper
    ) {
        return of(Collectors.summingLong(mapper));
    }

    public static BazaarActivityFold<List<BazaarActivityRecord>> toList() {
        return of(Collectors.toUnmodifiableList());
    }

    public static <R> BazaarActivityFold<R> reducing(
            R identity,
            Function<? super BazaarActivityRecord, R> mapper,
            BinaryOperator<R> operator
    ) {
        return of(Collectors.reducing(identity, mapper, operator));
    }

    // ── Single-pass combinators ───────────────────────────────────────────────

    public static <R> BazaarActivityFold<R> filtering(
            Predicate<? super BazaarActivityRecord> predicate,
            BazaarActivityFold<R> downstream
    ) {
        return of(Collectors.filtering(predicate, downstream.collector));
    }

    public BazaarActivityFold<R> filteredBy(Predicate<? super BazaarActivityRecord> predicate) {
        return filtering(predicate, this);
    }

    /**
     * Narrows the stream to instances of {@code type} and feeds them directly into
     * {@code downstream} without allocating intermediate streams or unchecked casts.
     */
    public static <T extends BazaarActivityRecord, R> BazaarActivityFold<R> ofType(
            Class<T> type,
            Collector<T, ?, R> downstream
    ) {
        return of(narrowCollector(type, downstream));
    }

    public static <A, B, R> BazaarActivityFold<R> teeing(
            BazaarActivityFold<A> first,
            BazaarActivityFold<B> second,
            BiFunction<A, B, R> merger
    ) {
        return of(Collectors.teeing(first.collector, second.collector, merger));
    }

    public static <K, V> BazaarActivityFold<Map<K, V>> groupingBy(
            Function<? super BazaarActivityRecord, K> classifier,
            BazaarActivityFold<V> downstream
    ) {
        return of(Collectors.groupingBy(classifier, downstream.collector));
    }

    public static <K, V, M extends Map<K, V>> BazaarActivityFold<M> groupingBy(
            Function<? super BazaarActivityRecord, K> classifier,
            Supplier<M> mapFactory,
            BazaarActivityFold<V> downstream
    ) {
        return of(Collectors.groupingBy(classifier, mapFactory, downstream.collector));
    }

    public <V> BazaarActivityFold<V> andThen(Function<? super R, V> finisher) {
        return of(Collectors.collectingAndThen(collector, finisher::apply));
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    private static <T extends BazaarActivityRecord, A, R> Collector<BazaarActivityRecord, A, R> narrowCollector(
            Class<T> type,
            Collector<T, A, R> downstream
    ) {
        Collector.Characteristics[] characteristics = downstream.characteristics()
                .toArray(Collector.Characteristics[]::new);
        return Collector.of(
                downstream.supplier(),
                (accumulator, record) -> {
                    if (type.isInstance(record)) {
                        downstream.accumulator().accept(accumulator, type.cast(record));
                    }
                },
                downstream.combiner(),
                downstream.finisher(),
                characteristics
        );
    }
}
