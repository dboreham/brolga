/*
 *  Copyright 2017 Alexey Andreev.
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing, software
 *  distributed under the License is distributed on an "AS IS" BASIS,
 *  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *  See the License for the specific language governing permissions and
 *  limitations under the License.
 */
/*
 *  Changed by the brolgac project: renamed from TeaVM's TCollectors to java.util.stream.Collectors,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.stream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IntSummaryStatistics;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

/**
 * The list and set collectors without arguments are shared constants, so asking for one
 * allocates nothing.
 */
public final class Collectors {
    private static final Collector<Object, ?, List<Object>> TO_LIST =
            Collector.of(ArrayList::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            });

    private static final Collector<Object, ?, List<Object>> TO_UNMODIFIABLE_LIST =
            Collector.of(ArrayList<Object>::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            }, List::copyOf);

    private static final Collector<Object, ?, Set<Object>> TO_UNMODIFIABLE_SET =
            Collector.of(ArrayList<Object>::new, List::add, (a, b) -> {
                a.addAll(b);
                return a;
            }, Set::copyOf);

    private Collectors() {
    }

    /**
     * Collects into the collection the factory makes. The factory is not checked here: a null
     * one fails when the collection is first made, as on the JVM.
     */
    public static <T, C extends Collection<T>> Collector<T, ?, C> toCollection(Supplier<C> collectionFactory) {
        return new CollectorImpl<T, C, C>(collectionFactory, Collection::add, (a, b) -> {
            a.addAll(b);
            return a;
        }, c -> c, CollectorImpl.characteristics(true));
    }

    @SuppressWarnings("unchecked")
    public static <T> Collector<T, ?, Set<T>> toSet() {
        return (Collector<T, ?, Set<T>>) (Collector<?, ?, ?>) ToSet.COLLECTOR;
    }

    /** Holds the toSet collector, so only a program that asks for it builds it and its HashSet. */
    private static final class ToSet {
        static final Collector<Object, ?, Set<Object>> COLLECTOR =
                Collector.of(HashSet::new, Set::add, (a, b) -> {
                    a.addAll(b);
                    return a;
                }, Collector.Characteristics.UNORDERED);
    }

    /**
     * Collects into a HashMap. Null keys are kept; a null value throws NullPointerException and a
     * repeated key throws IllegalStateException naming the key and both values.
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toMap(Function<? super T, ? extends K> keyMapper,
            Function<? super T, ? extends V> valueMapper) {
        return toMapOfUniqueKeys(keyMapper, valueMapper, HashMap::new);
    }

    private static <T, K, V, M extends Map<K, V>> Collector<T, ?, M> toMapOfUniqueKeys(
            Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper,
            Supplier<M> mapFactory) {
        BiConsumer<M, T> accumulator = (map, item) -> {
            K key = keyMapper.apply(item);
            putUnique(map, key, Objects.requireNonNull(valueMapper.apply(item)));
        };
        return new CollectorImpl<T, M, M>(mapFactory, accumulator, (a, b) -> {
            for (Map.Entry<K, V> e : b.entrySet()) {
                putUnique(a, e.getKey(), Objects.requireNonNull(e.getValue()));
            }
            return a;
        }, m -> m, CollectorImpl.characteristics(true));
    }

    private static <K, V> void putUnique(Map<K, V> map, K key, V value) {
        V old = map.putIfAbsent(key, value);
        if (old != null) {
            throw duplicateKey(key, old, value);
        }
    }

    private static IllegalStateException duplicateKey(Object key, Object first, Object second) {
        return new IllegalStateException("Duplicate key " + key + " (attempted merging values " + first + " and "
                + second + ")");
    }

    /**
     * Folds the right map into the left one. A key in both gets what the function makes of the left
     * value and the right one, and is removed when that is null.
     */
    private static <K, V, M extends Map<K, V>> BinaryOperator<M> mergingMaps(BinaryOperator<V> merge) {
        return (a, b) -> {
            for (Map.Entry<K, V> e : b.entrySet()) {
                a.merge(e.getKey(), e.getValue(), merge);
            }
            return a;
        };
    }

    public static <T, K, V> Collector<T, ?, Map<K, V>> toMap(Function<? super T, ? extends K> keyMapper,
            Function<? super T, ? extends V> valueMapper, BinaryOperator<V> mergeFunction) {
        return toMap(keyMapper, valueMapper, mergeFunction, HashMap::new);
    }

    /** Collects with Map.merge, so a null value throws and a merge result of null removes the key. */
    public static <T, K, V, M extends Map<K, V>> Collector<T, ?, M> toMap(Function<? super T, ? extends K> keyMapper,
            Function<? super T, ? extends V> valueMapper, BinaryOperator<V> mergeFunction, Supplier<M> mapFactory) {
        BiConsumer<M, T> accumulator =
                (map, item) -> map.merge(keyMapper.apply(item), valueMapper.apply(item), mergeFunction);
        return new CollectorImpl<T, M, M>(mapFactory, accumulator, mergingMaps(mergeFunction), m -> m,
                CollectorImpl.characteristics(true));
    }

    public static <T, K> Collector<T, ?, Map<K, List<T>>> groupingBy(Function<? super T, ? extends K> classifier) {
        return groupingBy(classifier, HashMap::new, toList());
    }

    public static <T, K, A, D> Collector<T, ?, Map<K, D>> groupingBy(Function<? super T, ? extends K> classifier,
            Collector<? super T, A, D> downstream) {
        return groupingBy(classifier, HashMap::new, downstream);
    }

    /**
     * Groups into the map the factory makes, one downstream container per key. A null key throws.
     * When the downstream collector has a finisher, it replaces each container once all elements
     * are in, and the result has no characteristics.
     */
    @SuppressWarnings("unchecked")
    public static <T, K, D, A, M extends Map<K, D>> Collector<T, ?, M> groupingBy(
            Function<? super T, ? extends K> classifier, Supplier<M> mapFactory,
            Collector<? super T, A, D> downstream) {
        Supplier<A> containers = downstream.supplier();
        BiConsumer<A, ? super T> into = downstream.accumulator();
        BinaryOperator<A> combine = downstream.combiner();
        boolean identity = downstream.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH);
        // Null when a container already is its own result.
        Function<A, D> finish = identity ? null : downstream.finisher();
        // Made once, not for each element.
        Function<K, A> fresh = key -> containers.get();
        BiConsumer<Map<K, A>, T> accumulator = (map, item) -> {
            K key = Objects.requireNonNull(classifier.apply(item), "element cannot be mapped to a null key");
            into.accept(map.computeIfAbsent(key, fresh), item);
        };
        // Until the finisher runs, the map holds containers under the type the factory gives its values.
        Function<Map<K, A>, M> finisher = map -> {
            if (finish != null) {
                map.replaceAll((key, container) -> (A) finish.apply(container));
            }
            return (M) map;
        };
        return new CollectorImpl<T, Map<K, A>, M>((Supplier<Map<K, A>>) (Supplier<?>) mapFactory, accumulator,
                mergingMaps(combine), finisher, CollectorImpl.characteristics(identity));
    }

    @SuppressWarnings("unchecked")
    public static <T> Collector<T, ?, List<T>> toList() {
        return (Collector<T, ?, List<T>>) (Collector<?, ?, ?>) TO_LIST;
    }

    @SuppressWarnings("unchecked")
    public static <T> Collector<T, ?, List<T>> toUnmodifiableList() {
        return (Collector<T, ?, List<T>>) (Collector<?, ?, ?>) TO_UNMODIFIABLE_LIST;
    }

    @SuppressWarnings("unchecked")
    public static <T> Collector<T, ?, Set<T>> toUnmodifiableSet() {
        return (Collector<T, ?, Set<T>>) (Collector<?, ?, ?>) TO_UNMODIFIABLE_SET;
    }

    public static Collector<CharSequence, ?, String> joining() {
        return joining("", "", "");
    }

    public static Collector<CharSequence, ?, String> joining(CharSequence delimiter) {
        return joining(delimiter, "", "");
    }

    /**
     * Joins the elements' text with the delimiter, between the prefix and the suffix. A null
     * element joins as "null". A null argument throws when a stream is collected.
     */
    public static Collector<CharSequence, ?, String> joining(CharSequence delimiter, CharSequence prefix,
            CharSequence suffix) {
        return Collector.<CharSequence, Joiner, String>of(() -> new Joiner(delimiter, prefix, suffix), Joiner::add,
                Joiner::merge, Joiner::result);
    }

    /** Passes each element's image to the downstream collector. */
    public static <T, U, A, R> Collector<T, ?, R> mapping(Function<? super T, ? extends U> mapper,
            Collector<? super U, A, R> downstream) {
        BiConsumer<A, ? super U> into = downstream.accumulator();
        return new CollectorImpl<T, A, R>(downstream.supplier(), (a, item) -> into.accept(a, mapper.apply(item)),
                downstream.combiner(), downstream.finisher(), downstream.characteristics());
    }

    /**
     * Passes the elements of each element's stream to the downstream collector, then closes the
     * stream. A null stream has no elements.
     */
    public static <T, U, A, R> Collector<T, ?, R> flatMapping(
            Function<? super T, ? extends Stream<? extends U>> mapper, Collector<? super U, A, R> downstream) {
        BiConsumer<A, ? super U> into = downstream.accumulator();
        BiConsumer<A, T> accumulator = (a, item) -> {
            try (Stream<? extends U> mapped = mapper.apply(item)) {
                if (mapped != null) {
                    mapped.sequential().forEach(element -> into.accept(a, element));
                }
            }
        };
        return new CollectorImpl<T, A, R>(downstream.supplier(), accumulator, downstream.combiner(),
                downstream.finisher(), downstream.characteristics());
    }

    /** Passes on the elements the predicate accepts. */
    public static <T, A, R> Collector<T, ?, R> filtering(Predicate<? super T> predicate,
            Collector<? super T, A, R> downstream) {
        BiConsumer<A, ? super T> into = downstream.accumulator();
        BiConsumer<A, T> accumulator = (a, item) -> {
            if (predicate.test(item)) {
                into.accept(a, item);
            }
        };
        return new CollectorImpl<T, A, R>(downstream.supplier(), accumulator, downstream.combiner(),
                downstream.finisher(), downstream.characteristics());
    }

    /** Applies a further function to the downstream collector's result. */
    public static <T, A, R, RR> Collector<T, A, RR> collectingAndThen(Collector<T, A, R> downstream,
            Function<R, RR> finisher) {
        Objects.requireNonNull(finisher);
        return new CollectorImpl<T, A, RR>(downstream.supplier(), downstream.accumulator(), downstream.combiner(),
                downstream.finisher().andThen(finisher),
                shared(downstream.characteristics(), downstream.characteristics()));
    }

    public static <T> Collector<T, ?, Long> counting() {
        return Collector.<T, long[], Long>of(() -> new long[1], (count, item) -> count[0]++, (a, b) -> {
            a[0] += b[0];
            return a;
        }, count -> count[0]);
    }

    public static <T> Collector<T, ?, Optional<T>> minBy(Comparator<? super T> comparator) {
        return reducing(BinaryOperator.minBy(comparator));
    }

    public static <T> Collector<T, ?, Optional<T>> maxBy(Comparator<? super T> comparator) {
        return reducing(BinaryOperator.maxBy(comparator));
    }

    public static <T> Collector<T, ?, Integer> summingInt(ToIntFunction<? super T> mapper) {
        return Collector.<T, int[], Integer>of(() -> new int[1], (sum, item) -> sum[0] += mapper.applyAsInt(item),
                (a, b) -> {
                    a[0] += b[0];
                    return a;
                }, sum -> sum[0]);
    }

    public static <T> Collector<T, ?, Long> summingLong(ToLongFunction<? super T> mapper) {
        return Collector.<T, RunningSum, Long>of(RunningSum::new,
                (sum, item) -> sum.addWhole(mapper.applyAsLong(item)), RunningSum::merge, RunningSum::wholeTotal);
    }

    /*
     * The sums and averages keep their own containers. The summary statistics classes format text,
     * which would link the formatter into every program that averages.
     */

    public static <T> Collector<T, ?, Double> summingDouble(ToDoubleFunction<? super T> mapper) {
        return Collector.<T, RunningSum, Double>of(RunningSum::new,
                (sum, item) -> sum.add(mapper.applyAsDouble(item)), RunningSum::merge, RunningSum::total);
    }

    public static <T> Collector<T, ?, Double> averagingInt(ToIntFunction<? super T> mapper) {
        return Collector.<T, RunningSum, Double>of(RunningSum::new,
                (sum, item) -> sum.addWhole(mapper.applyAsInt(item)), RunningSum::merge, RunningSum::wholeAverage);
    }

    public static <T> Collector<T, ?, Double> averagingLong(ToLongFunction<? super T> mapper) {
        return Collector.<T, RunningSum, Double>of(RunningSum::new,
                (sum, item) -> sum.addWhole(mapper.applyAsLong(item)), RunningSum::merge, RunningSum::wholeAverage);
    }

    public static <T> Collector<T, ?, Double> averagingDouble(ToDoubleFunction<? super T> mapper) {
        return Collector.<T, RunningSum, Double>of(RunningSum::new,
                (sum, item) -> sum.add(mapper.applyAsDouble(item)), RunningSum::merge,
                sum -> sum.count == 0 ? 0.0 : sum.total() / sum.count);
    }

    public static <T> Collector<T, ?, IntSummaryStatistics> summarizingInt(ToIntFunction<? super T> mapper) {
        return Collector.<T, IntSummaryStatistics>of(IntSummaryStatistics::new,
                (statistics, item) -> statistics.accept(mapper.applyAsInt(item)), (a, b) -> {
                    a.combine(b);
                    return a;
                });
    }

    public static <T> Collector<T, ?, LongSummaryStatistics> summarizingLong(ToLongFunction<? super T> mapper) {
        return Collector.<T, LongSummaryStatistics>of(LongSummaryStatistics::new,
                (statistics, item) -> statistics.accept(mapper.applyAsLong(item)), (a, b) -> {
                    a.combine(b);
                    return a;
                });
    }

    public static <T> Collector<T, ?, DoubleSummaryStatistics> summarizingDouble(ToDoubleFunction<? super T> mapper) {
        return Collector.<T, DoubleSummaryStatistics>of(DoubleSummaryStatistics::new,
                (statistics, item) -> statistics.accept(mapper.applyAsDouble(item)), (a, b) -> {
                    a.combine(b);
                    return a;
                });
    }

    public static <T> Collector<T, ?, T> reducing(T identity, BinaryOperator<T> op) {
        return reducing(identity, item -> item, op);
    }

    /** Folds the elements' images onto the identity, in encounter order. */
    public static <T, U> Collector<T, ?, U> reducing(U identity, Function<? super T, ? extends U> mapper,
            BinaryOperator<U> op) {
        return Collector.<T, Reduction<U>, U>of(() -> new Reduction<>(identity),
                (r, item) -> r.value = op.apply(r.value, mapper.apply(item)), (a, b) -> {
                    a.value = op.apply(a.value, b.value);
                    return a;
                }, r -> r.value);
    }

    /** Folds the elements in encounter order. The result is empty for no elements or a null fold. */
    public static <T> Collector<T, ?, Optional<T>> reducing(BinaryOperator<T> op) {
        return Collector.<T, Reduction<T>, Optional<T>>of(() -> new Reduction<>(null), (r, item) -> r.add(item, op),
                (a, b) -> {
                    if (b.present) {
                        a.add(b.value, op);
                    }
                    return a;
                }, r -> Optional.ofNullable(r.value));
    }

    public static <T, K> Collector<T, ?, ConcurrentMap<K, List<T>>> groupingByConcurrent(
            Function<? super T, ? extends K> classifier) {
        return groupingByConcurrent(classifier, ConcurrentHashMap::new, toList());
    }

    public static <T, K, A, D> Collector<T, ?, ConcurrentMap<K, D>> groupingByConcurrent(
            Function<? super T, ? extends K> classifier, Collector<? super T, A, D> downstream) {
        return groupingByConcurrent(classifier, ConcurrentHashMap::new, downstream);
    }

    public static <T, K, A, D, M extends ConcurrentMap<K, D>> Collector<T, ?, M> groupingByConcurrent(
            Function<? super T, ? extends K> classifier, Supplier<M> mapFactory,
            Collector<? super T, A, D> downstream) {
        return concurrent(groupingBy(classifier, mapFactory, downstream));
    }

    public static <T> Collector<T, ?, Map<Boolean, List<T>>> partitioningBy(Predicate<? super T> predicate) {
        return partitioningBy(predicate, toList());
    }

    /**
     * Splits the elements by the predicate into two downstream containers. The map has both keys,
     * whether or not any element reached them.
     */
    @SuppressWarnings("unchecked")
    public static <T, D, A> Collector<T, ?, Map<Boolean, D>> partitioningBy(Predicate<? super T> predicate,
            Collector<? super T, A, D> downstream) {
        Supplier<A> containers = downstream.supplier();
        BiConsumer<A, ? super T> into = downstream.accumulator();
        BinaryOperator<A> merge = downstream.combiner();
        Supplier<Map<Boolean, A>> factory = () -> {
            Map<Boolean, A> map = new HashMap<>();
            map.put(false, containers.get());
            map.put(true, containers.get());
            return map;
        };
        BiConsumer<Map<Boolean, A>, T> accumulator = (map, item) -> into.accept(map.get(predicate.test(item)), item);
        BinaryOperator<Map<Boolean, A>> combiner = (a, b) -> {
            a.put(false, merge.apply(a.get(false), b.get(false)));
            a.put(true, merge.apply(a.get(true), b.get(true)));
            return a;
        };
        if (downstream.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH)) {
            return new CollectorImpl<T, Map<Boolean, A>, Map<Boolean, D>>(factory, accumulator, combiner,
                    map -> (Map<Boolean, D>) map, CollectorImpl.characteristics(true));
        }
        Function<A, A> finish = (Function<A, A>) downstream.finisher();
        return new CollectorImpl<T, Map<Boolean, A>, Map<Boolean, D>>(factory, accumulator, combiner, map -> {
            map.replaceAll((k, v) -> finish.apply(v));
            return (Map<Boolean, D>) map;
        }, CollectorImpl.characteristics(false));
    }

    public static <T, K, V> Collector<T, ?, ConcurrentMap<K, V>> toConcurrentMap(
            Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper) {
        return concurrent(Collectors.<T, K, V, ConcurrentMap<K, V>>toMapOfUniqueKeys(keyMapper, valueMapper,
                ConcurrentHashMap::new));
    }

    public static <T, K, V> Collector<T, ?, ConcurrentMap<K, V>> toConcurrentMap(
            Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper,
            BinaryOperator<V> mergeFunction) {
        return toConcurrentMap(keyMapper, valueMapper, mergeFunction, ConcurrentHashMap::new);
    }

    public static <T, K, V, M extends ConcurrentMap<K, V>> Collector<T, ?, M> toConcurrentMap(
            Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper,
            BinaryOperator<V> mergeFunction, Supplier<M> mapFactory) {
        return concurrent(toMap(keyMapper, valueMapper, mergeFunction, mapFactory));
    }

    /** Feeds every element to both collectors and merges their two results. */
    public static <T, R1, R2, R> Collector<T, ?, R> teeing(Collector<? super T, ?, R1> downstream1,
            Collector<? super T, ?, R2> downstream2, BiFunction<? super R1, ? super R2, R> merger) {
        return tee(downstream1, downstream2, merger);
    }

    /** {@link #teeing} with the two containers' types named. */
    private static <T, A1, A2, R1, R2, R> Collector<T, Pair<A1, A2>, R> tee(Collector<? super T, A1, R1> first,
            Collector<? super T, A2, R2> second, BiFunction<? super R1, ? super R2, R> merger) {
        Supplier<A1> firstContainer = first.supplier();
        Supplier<A2> secondContainer = second.supplier();
        BiConsumer<A1, ? super T> intoFirst = first.accumulator();
        BiConsumer<A2, ? super T> intoSecond = second.accumulator();
        BinaryOperator<A1> mergeFirst = first.combiner();
        BinaryOperator<A2> mergeSecond = second.combiner();
        Function<A1, R1> finishFirst = first.finisher();
        Function<A2, R2> finishSecond = second.finisher();
        Objects.requireNonNull(merger);
        return new CollectorImpl<T, Pair<A1, A2>, R>(
                () -> new Pair<>(firstContainer.get(), secondContainer.get()),
                (pair, item) -> {
                    intoFirst.accept(pair.first, item);
                    intoSecond.accept(pair.second, item);
                },
                (a, b) -> new Pair<>(mergeFirst.apply(a.first, b.first), mergeSecond.apply(a.second, b.second)),
                pair -> merger.apply(finishFirst.apply(pair.first), finishSecond.apply(pair.second)),
                shared(first.characteristics(), second.characteristics()));
    }

    /** The characteristics both sets have, apart from IDENTITY_FINISH. */
    private static Set<Collector.Characteristics> shared(Set<Collector.Characteristics> a,
            Set<Collector.Characteristics> b) {
        Collector.Characteristics[] kept = new Collector.Characteristics[2];
        int n = 0;
        if (a.contains(Collector.Characteristics.CONCURRENT) && b.contains(Collector.Characteristics.CONCURRENT)) {
            kept[n++] = Collector.Characteristics.CONCURRENT;
        }
        if (a.contains(Collector.Characteristics.UNORDERED) && b.contains(Collector.Characteristics.UNORDERED)) {
            kept[n++] = Collector.Characteristics.UNORDERED;
        }
        return CollectorImpl.characteristics(false, Arrays.copyOf(kept, n));
    }

    /** The same collector, declared concurrent and unordered. */
    private static <T, A, R> Collector<T, A, R> concurrent(Collector<T, A, R> collector) {
        boolean identity = collector.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH);
        return new CollectorImpl<T, A, R>(collector.supplier(), collector.accumulator(), collector.combiner(),
                collector.finisher(), CollectorImpl.characteristics(identity, Collector.Characteristics.CONCURRENT,
                        Collector.Characteristics.UNORDERED));
    }

    /**
     * Collects into a value-based map that rejects null keys and values and throws
     * IllegalStateException on a duplicate key.
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toUnmodifiableMap(
            Function<? super T, ? extends K> keyMapper,
            Function<? super T, ? extends V> valueMapper) {
        Objects.requireNonNull(keyMapper);
        Objects.requireNonNull(valueMapper);
        return Collector.<T, Entries<K, V>, Map<K, V>>of(Entries::new, (e, item) -> {
            K key = Objects.requireNonNull(keyMapper.apply(item));
            V value = Objects.requireNonNull(valueMapper.apply(item));
            e.add(key, value);
        }, Entries::merge, Entries::toMap);
    }

    /**
     * As {@link #toUnmodifiableMap(Function, Function)}, merging the values of a repeated key. A
     * merge result of null removes the key.
     */
    public static <T, K, V> Collector<T, ?, Map<K, V>> toUnmodifiableMap(Function<? super T, ? extends K> keyMapper,
            Function<? super T, ? extends V> valueMapper, BinaryOperator<V> mergeFunction) {
        Objects.requireNonNull(keyMapper);
        Objects.requireNonNull(valueMapper);
        Objects.requireNonNull(mergeFunction);
        Collector<T, ?, Map<K, V>> merged = toMap(item -> Objects.requireNonNull(keyMapper.apply(item)),
                item -> Objects.requireNonNull(valueMapper.apply(item)), mergeFunction);
        return collectingAndThen(merged, Map::copyOf);
    }

    private static final class Joiner {
        private final String delimiter;
        private final String prefix;
        private final String suffix;
        private final StringBuilder text = new StringBuilder();
        private boolean empty = true;

        Joiner(CharSequence delimiter, CharSequence prefix, CharSequence suffix) {
            this.delimiter = delimiter.toString();
            this.prefix = prefix.toString();
            this.suffix = suffix.toString();
        }

        void add(CharSequence item) {
            // A null item joins as "null"; one whose toString() returns null throws.
            append(item == null ? "null" : Objects.requireNonNull(item.toString()));
        }

        Joiner merge(Joiner other) {
            if (!other.empty) {
                append(other.text.toString());
            }
            return this;
        }

        private void append(String piece) {
            if (!empty) {
                text.append(delimiter);
            }
            empty = false;
            text.append(piece);
        }

        String result() {
            String joined = text.toString();
            return prefix.isEmpty() && suffix.isEmpty() ? joined : prefix + joined + suffix;
        }
    }

    /**
     * A sum and a count. Doubles add with Kahan compensation, as {@link DoubleSummaryStatistics}
     * keeps its sum, and the plain sum answers when compensation turns an infinite sum into NaN.
     * Ints and longs add exactly, wrapping as long addition does.
     */
    private static final class RunningSum {
        private double sum;
        private double overshoot;
        private double plain;
        private long whole;
        long count;

        void add(double value) {
            count++;
            plain += value;
            compensate(value);
        }

        void addWhole(long value) {
            count++;
            whole += value;
        }

        RunningSum merge(RunningSum other) {
            count += other.count;
            plain += other.plain;
            whole += other.whole;
            compensate(other.sum);
            compensate(-other.overshoot);
            return this;
        }

        long wholeTotal() {
            return whole;
        }

        double total() {
            return Double.isNaN(sum) ? plain : sum;
        }

        double wholeAverage() {
            return count == 0 ? 0.0 : (double) whole / count;
        }

        private void compensate(double value) {
            double corrected = value - overshoot;
            double next = sum + corrected;
            overshoot = (next - sum) - corrected;
            sum = next;
        }
    }

    private static final class Reduction<V> {
        V value;
        boolean present;

        Reduction(V value) {
            this.value = value;
        }

        void add(V item, BinaryOperator<V> op) {
            if (present) {
                value = op.apply(value, item);
            } else {
                value = item;
                present = true;
            }
        }
    }

    private static final class Pair<A, B> {
        final A first;
        final B second;

        Pair(A first, B second) {
            this.first = first;
            this.second = second;
        }
    }

    private static final class Entries<K, V> {
        final HashMap<K, V> seen = new HashMap<>();
        final ArrayList<Map.Entry<K, V>> entries = new ArrayList<>();

        void add(K key, V value) {
            if (seen.containsKey(key)) {
                throw duplicateKey(key, seen.get(key), value);
            }
            seen.put(key, value);
            entries.add(Map.entry(key, value));
        }

        Entries<K, V> merge(Entries<K, V> other) {
            for (Map.Entry<K, V> e : other.entries) {
                add(e.getKey(), e.getValue());
            }
            return this;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        Map<K, V> toMap() {
            return Map.ofEntries(entries.toArray(new Map.Entry[0]));
        }
    }
}
