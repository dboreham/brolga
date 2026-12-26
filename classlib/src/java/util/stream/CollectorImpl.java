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
 *  Changed by the brolgac project: renamed from TeaVM's TCollectorImpl to java.util.stream.CollectorImpl,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.stream;

import java.util.AbstractSet;
import java.util.Iterator;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;

class CollectorImpl<T, A, R> implements Collector<T, A, R> {
    private Supplier<A> supplier;
    private BiConsumer<A, T> accumulator;
    private BinaryOperator<A> combiner;
    private Function<A, R> finisher;
    private Set<Characteristics> characteristics;

    CollectorImpl(Supplier<A> supplier, BiConsumer<A, T> accumulator, BinaryOperator<A> combiner,
            Function<A, R> finisher, Set<Characteristics> characteristics) {
        this.supplier = supplier;
        this.accumulator = accumulator;
        this.combiner = combiner;
        this.finisher = finisher;
        this.characteristics = characteristics;
    }

    @Override
    public Supplier<A> supplier() {
        return supplier;
    }

    @Override
    public BiConsumer<A, T> accumulator() {
        return accumulator;
    }

    @Override
    public BinaryOperator<A> combiner() {
        return combiner;
    }

    @Override
    public Function<A, R> finisher() {
        return finisher;
    }

    @Override
    public Set<Characteristics> characteristics() {
        return characteristics;
    }

    /**
     * An unmodifiable set of the given characteristics, plus IDENTITY_FINISH when asked, in
     * declaration order as an EnumSet would iterate. EnumSet, or a hash set behind
     * Collections.unmodifiableSet, would make far more library code reachable for three values.
     */
    static Set<Characteristics> characteristics(boolean identityFinish, Characteristics... given) {
        int bits = identityFinish ? 1 << Characteristics.IDENTITY_FINISH.ordinal() : 0;
        for (Characteristics one : given) {
            bits |= 1 << one.ordinal();
        }
        int mask = bits;
        return new AbstractSet<Characteristics>() {
            @Override
            public Iterator<Characteristics> iterator() {
                return new Iterator<Characteristics>() {
                    private int left = mask;

                    @Override
                    public boolean hasNext() {
                        return left != 0;
                    }

                    @Override
                    public Characteristics next() {
                        if (left == 0) {
                            throw new NoSuchElementException();
                        }
                        int ordinal = Integer.numberOfTrailingZeros(left);
                        // Clears the lowest set bit.
                        left &= left - 1;
                        return Characteristics.values()[ordinal];
                    }
                };
            }

            @Override
            public int size() {
                return Integer.bitCount(mask);
            }

            @Override
            public boolean contains(Object o) {
                return o instanceof Characteristics one && (mask & 1 << one.ordinal()) != 0;
            }
        };
    }
}
