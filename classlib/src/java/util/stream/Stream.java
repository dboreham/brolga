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
 *  Changed by the brolgac project: renamed from TeaVM's TStream to java.util.stream.Stream,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.stream;

import java.util.Spliterator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;
import java.util.function.UnaryOperator;
import java.util.TemplateCollections;
import java.util.Collection;
import java.util.Iterator;
import java.util.Objects;

public interface Stream<T> extends BaseStream<T, Stream<T>> {
    interface Builder<T> extends Consumer<T> {
        @Override
        void accept(T t);

        default Builder<T> add(T t) {
            accept(t);
            return this;
        }

        Stream<T> build();
    }

    Stream<T> filter(Predicate<? super T> predicate);

    <R> Stream<R> map(Function<? super T, ? extends R> mapper);

    IntStream mapToInt(ToIntFunction<? super T> mapper);

    LongStream mapToLong(ToLongFunction<? super T> mapper);

    DoubleStream mapToDouble(ToDoubleFunction<? super T> mapper);

    <R> Stream<R> flatMap(Function<? super T, ? extends Stream<? extends R>> mapper);

    IntStream flatMapToInt(Function<? super T, ? extends IntStream> mapper);

    LongStream flatMapToLong(Function<? super T, ? extends LongStream> mapper);

    DoubleStream flatMapToDouble(Function<? super T, ? extends DoubleStream> mapper);

    default <R> Stream<R> mapMulti(BiConsumer<? super T, ? super Consumer<R>> mapper) {
        Objects.requireNonNull(mapper);
        return flatMap(e -> {
            Stream.Builder<R> builder = builder();
            mapper.accept(e, builder);
            return builder.build();
        });
    }

    default IntStream mapMultiToInt(BiConsumer<? super T, ? super IntConsumer> mapper) {
        Objects.requireNonNull(mapper);
        return flatMapToInt(e -> {
            IntStream.Builder builder = IntStream.builder();
            mapper.accept(e, builder);
            return builder.build();
        });
    }

    default LongStream mapMultiToLong(BiConsumer<? super T, ? super LongConsumer> mapper) {
        Objects.requireNonNull(mapper);
        return flatMapToLong(e -> {
            LongStream.Builder builder = LongStream.builder();
            mapper.accept(e, builder);
            return builder.build();
        });
    }

    default DoubleStream mapMultiToDouble(BiConsumer<? super T, ? super DoubleConsumer> mapper) {
        Objects.requireNonNull(mapper);
        return flatMapToDouble(e -> {
            DoubleStream.Builder builder = DoubleStream.builder();
            mapper.accept(e, builder);
            return builder.build();
        });
    }

    Stream<T> distinct();

    Stream<T> sorted();

    Stream<T> sorted(Comparator<? super T> comparator);

    Stream<T> peek(Consumer<? super T> action);

    Stream<T> limit(long maxSize);

    default Stream<T> takeWhile(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        return StreamSupport.stream(new Taking.OfRef<>(spliterator(), predicate), isParallel())
                .onClose(this::close);
    }

    default Stream<T> dropWhile(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        return StreamSupport.stream(new Dropping.OfRef<>(spliterator(), predicate), isParallel())
                .onClose(this::close);
    }

    Stream<T> skip(long n);

    default <R> Stream<R> gather(Gatherer<? super T, ?, R> gatherer) {
        return StreamSupport.stream(spliterator(), isParallel()).onClose(this::close).gather(gatherer);
    }

    void forEach(Consumer<? super T> action);

    void forEachOrdered(Consumer<? super T> action);

    Object[] toArray();

    <A> A[] toArray(IntFunction<A[]> generator);

    T reduce(T identity, BinaryOperator<T> accumulator);

    Optional<T> reduce(BinaryOperator<T> accumulator);

    <U> U reduce(U identity, BiFunction<U, ? super T, U> accumulator, BinaryOperator<U> combiner);

    <R> R collect(Supplier<R> supplier, BiConsumer<R, ? super T> accumulator, BiConsumer<R, R> combiner);

    <R, A> R collect(Collector<? super T, A, R> collector);

    Optional<T> min(Comparator<? super T> comparator);

    Optional<T> max(Comparator<? super T> comparator);

    long count();

    boolean anyMatch(Predicate<? super T> predicate);

    boolean allMatch(Predicate<? super T> predicate);

    boolean noneMatch(Predicate<? super T> predicate);

    Optional<T> findFirst();

    Optional<T> findAny();

    static <T> Stream.Builder<T> builder() {
        return new ObjSources.Builder<>();
    }

    static <T> Stream<T> empty() {
        return new ObjSources.OfArray<>(new Object[0], 0, 0, Spliterator.SUBSIZED);
    }

    static <T> Stream<T> of(T t) {
        return new ObjSources.OfArray<>(new Object[] {t}, 0, 1, Pipe.VALUES);
    }

    static <T> Stream<T> ofNullable(T t) {
        return t == null ? empty() : of(t);
    }

    @SafeVarargs
    @SuppressWarnings("varargs")
    static <T> Stream<T> of(T... values) {
        return new ObjSources.OfArray<>(values, 0, values.length, Pipe.VALUES);
    }

    static <T> Stream<T> iterate(T seed, UnaryOperator<T> f) {
        Objects.requireNonNull(f);
        return new ObjSources.Iterate<>(seed, null, f);
    }

    static <T> Stream<T> iterate(T seed, Predicate<? super T> hasNext, UnaryOperator<T> next) {
        Objects.requireNonNull(hasNext);
        Objects.requireNonNull(next);
        return new ObjSources.Iterate<>(seed, hasNext, next);
    }

    static <T> Stream<T> generate(Supplier<? extends T> s) {
        Objects.requireNonNull(s);
        return new ObjSources.Generate<>(s, -1);
    }

    static <T> Stream<T> concat(Stream<? extends T> a, Stream<? extends T> b) {
        Objects.requireNonNull(a);
        Objects.requireNonNull(b);
        return ObjSources.concat(a, b);
    }

    default List<T> toList() {
        return new TemplateCollections.ListAllowingNulls<>(toArray());
    }

    /** A stream over the collection, which binds to its elements when the terminal operation starts. */
    static <T> Stream<T> __jrtFromCollection(Collection<T> collection) {
        return new ObjSources.OfCollection<>(collection);
    }

    /**
     * A stream over the collection that runs the traversal when the pipeline cannot stop early. The
     * traversal feeds every element it visits and then checks for modification, as the JVM does.
     */
    static <T> Stream<T> __jrtFromTraversal(Collection<T> collection, Consumer<Consumer<T>> traversal) {
        return new ObjSources.OfTraversal<>(collection, traversal);
    }

    /** A collection's stream over its array range. Later writes to the array show, as on the JVM. */
    static <T> Stream<T> __jrtFromArray(T[] array, int from, int to, int characteristics) {
        return new ObjSources.OfArray<>(array, from, to, characteristics & ~Spliterator.SIZED);
    }

    /** Arrays.stream over part of an array, after Arrays has checked the bounds. */
    static <T> Stream<T> __jrtFromRange(T[] array, int from, int to) {
        return new ObjSources.OfArray<>(array, from, to, Pipe.VALUES);
    }

    /** A stream over the list's backing array, with the JVM's modification checks. */
    static <T> Stream<T> __jrtFromArrayList(ArrayList<T> list) {
        return new ObjSources.OfArrayList<>(list, list::spliterator, 0, null, null);
    }

    /** A sublist's stream over the list's backing array, with the sublist's size and change count. */
    static <T> Stream<T> __jrtFromArrayList(ArrayList<T> list, Supplier<Spliterator<T>> traversal, int from,
            IntSupplier size, IntSupplier changes) {
        return new ObjSources.OfArrayList<>(list, traversal, from, size, changes);
    }

    /** A stream over the elements an iterator yields, taken from the supplier at the terminal operation. */
    static <T> Stream<T> __jrtFromIterator(Supplier<? extends Iterator<? extends T>> iterator, int characteristics) {
        return new ObjSources.OfIterator<>(iterator, characteristics);
    }
}
