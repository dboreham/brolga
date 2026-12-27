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
 *  Changed by the brolgac project: renamed from TeaVM's TIntStream to java.util.stream.IntStream,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.stream;

import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.ObjIntConsumer;
import java.util.function.Supplier;
import java.util.IntSummaryStatistics;
import java.util.Objects;

public interface IntStream extends BaseStream<Integer, IntStream> {
    interface Builder extends IntConsumer {
        @Override
        void accept(int t);

        default Builder add(int t) {
            accept(t);
            return this;
        }

        IntStream build();
    }

    IntStream filter(IntPredicate predicate);

    IntStream map(IntUnaryOperator mapper);

    <U> Stream<U> mapToObj(IntFunction<? extends U> mapper);

    LongStream mapToLong(IntToLongFunction mapper);

    DoubleStream mapToDouble(IntToDoubleFunction mapper);

    IntStream flatMap(IntFunction<? extends IntStream> mapper);

    default IntStream mapMulti(IntMapMultiConsumer mapper) {
        Objects.requireNonNull(mapper);
        return flatMap(e -> {
            Builder builder = builder();
            mapper.accept(e, builder);
            return builder.build();
        });
    }

    IntStream distinct();

    IntStream sorted();

    IntStream peek(IntConsumer action);

    IntStream limit(long maxSize);

    default IntStream takeWhile(IntPredicate predicate) {
        Objects.requireNonNull(predicate);
        return StreamSupport.intStream(new Taking.OfInt(spliterator(), predicate), isParallel())
                .onClose(this::close);
    }

    default IntStream dropWhile(IntPredicate predicate) {
        Objects.requireNonNull(predicate);
        return StreamSupport.intStream(new Dropping.OfInt(spliterator(), predicate), isParallel())
                .onClose(this::close);
    }

    IntStream skip(long n);

    void forEach(IntConsumer action);

    void forEachOrdered(IntConsumer action);

    int[] toArray();

    int reduce(int identity, IntBinaryOperator accumulator);

    OptionalInt reduce(IntBinaryOperator op);

    <R> R collect(Supplier<R> supplier, ObjIntConsumer<R> accumulator, BiConsumer<R, R> combiner);

    int sum();

    OptionalInt min();

    OptionalInt max();

    long count();

    OptionalDouble average();

    IntSummaryStatistics summaryStatistics();

    boolean anyMatch(IntPredicate predicate);

    boolean allMatch(IntPredicate predicate);

    boolean noneMatch(IntPredicate predicate);

    OptionalInt findFirst();

    OptionalInt findAny();

    LongStream asLongStream();

    DoubleStream asDoubleStream();

    Stream<Integer> boxed();

    @Override
    IntStream sequential();

    @Override
    IntStream parallel();

    @Override
    PrimitiveIterator.OfInt iterator();

    @Override
    Spliterator.OfInt spliterator();

    static Builder builder() {
        return new IntSources.Builder();
    }

    static IntStream empty() {
        return new IntSources.OfArray(new int[0], 0, 0, Spliterator.SUBSIZED);
    }

    static IntStream of(int t) {
        return new IntSources.OfArray(new int[] {t}, 0, 1, Pipe.VALUES);
    }

    static IntStream of(int... values) {
        return new IntSources.OfArray(values, 0, values.length, Pipe.VALUES);
    }

    static IntStream iterate(int seed, IntUnaryOperator f) {
        Objects.requireNonNull(f);
        return new IntSources.Iterate(seed, null, f);
    }

    static IntStream iterate(int seed, IntPredicate hasNext, IntUnaryOperator next) {
        Objects.requireNonNull(hasNext);
        Objects.requireNonNull(next);
        return new IntSources.Iterate(seed, hasNext, next);
    }

    static IntStream generate(IntSupplier s) {
        Objects.requireNonNull(s);
        return new IntSources.Generate(s, -1);
    }

    static IntStream range(int startInclusive, int endExclusive) {
        return new IntSources.Range(startInclusive, (long) endExclusive);
    }

    static IntStream rangeClosed(int startInclusive, int endInclusive) {
        return new IntSources.Range(startInclusive, (long) endInclusive + 1);
    }

    static IntStream concat(IntStream a, IntStream b) {
        Objects.requireNonNull(a);
        Objects.requireNonNull(b);
        return IntSources.concat(a, b);
    }

    /** The UTF-16 units of the text, read when the terminal operation starts. */
    static IntStream __jrtChars(CharSequence text) {
        return new IntSources.Chars(text, false);
    }

    /** String.chars: a String receiver lets charAt compile to an inline load. */
    static IntStream __jrtStringChars(String text) {
        return new IntSources.StringChars(text);
    }

    /** The code points of the text, read when the terminal operation starts. */
    static IntStream __jrtCodePoints(CharSequence text) {
        return new IntSources.Chars(text, true);
    }

    /** The values an iterator yields, taken from the supplier at the terminal operation. */
    static IntStream __jrtFromIterator(Supplier<? extends PrimitiveIterator.OfInt> iterator, int characteristics) {
        return new IntSources.OfIterator(iterator, characteristics);
    }

    /** Arrays.stream over part of an array, after Arrays has checked the bounds. */
    static IntStream __jrtFromArray(int[] array, int from, int to) {
        return new IntSources.OfArray(array, from, to, Pipe.VALUES);
    }

    @FunctionalInterface
    interface IntMapMultiConsumer {
        void accept(int value, IntConsumer ic);
    }
}
