/*
 *  Copyright 2014 Alexey Andreev.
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
 *  Changed by the brolgac project: renamed from TeaVM's TComparator to java.util.Comparator,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util;

import java.util.function.Function;
import java.util.function.ToDoubleFunction;
import java.util.function.ToIntFunction;
import java.util.function.ToLongFunction;

/**
 *
 * @author Alexey Andreev
 * @param <T>
 */
@FunctionalInterface
public interface Comparator<T> {
    int compare(T o1, T o2);

    default Comparator<T> reversed() {
        return (a, b) -> compare(b, a);
    }

    // brolgac: the factories and combining methods here refuse a null argument at the call.
    default Comparator<T> thenComparing(Comparator<? super T> other) {
        Objects.requireNonNull(other);
        return (a, b) -> {
            int r = compare(a, b);
            if (r == 0) {
                r = other.compare(a, b);
            }
            return r;
        };
    }

    default <U> Comparator<T> thenComparing(Function<? super T, ? extends U> keyExtractor,
            Comparator<? super U> keyComparator) {
        return thenComparing(comparing(keyExtractor, keyComparator));
    }

    default <U extends Comparable<? super U>> Comparator<T> thenComparing(
            Function<? super T, ? extends U> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> {
            int r = compare(a, b);
            if (r == 0) {
                U k = keyExtractor.apply(a);
                U m = keyExtractor.apply(b);
                r = k.compareTo(m);
            }
            return r;
        };
    }

    default Comparator<T> thenComparingInt(ToIntFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> {
            int r = compare(a, b);
            if (r == 0) {
                r = Integer.compare(keyExtractor.applyAsInt(a), keyExtractor.applyAsInt(b));
            }
            return r;
        };
    }

    default Comparator<T> thenComparingLong(ToLongFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> {
            int r = compare(a, b);
            if (r == 0) {
                r = Long.compare(keyExtractor.applyAsLong(a), keyExtractor.applyAsLong(b));
            }
            return r;
        };
    }

    default Comparator<T> thenComparingDouble(ToDoubleFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> {
            int r = compare(a, b);
            if (r == 0) {
                r = Double.compare(keyExtractor.applyAsDouble(a), keyExtractor.applyAsDouble(b));
            }
            return r;
        };
    }

    static <T, U> Comparator<T> comparing(Function<? super T, ? extends U> keyExtractor,
            Comparator<? super U> keyComparator) {
        Objects.requireNonNull(keyExtractor);
        Objects.requireNonNull(keyComparator);
        return (a, b) -> keyComparator.compare(keyExtractor.apply(a), keyExtractor.apply(b));
    }

    static <T, U extends Comparable<? super U>> Comparator<T> comparing(
            Function<? super T, ? extends U> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> {
            U k = keyExtractor.apply(a);
            U m = keyExtractor.apply(b);
            return k.compareTo(m);
        };
    }

    static <T extends Comparable<? super T>> Comparator<T> naturalOrder() {
        return NaturalOrder.instance();
    }

    static <T extends Comparable<? super T>> Comparator<T> reverseOrder() {
        return Collections.reverseOrder();
    }

    // brolgac: a null comparator counts all non-null values as equal, in nullsLast too.
    static <T> Comparator<T> nullsFirst(Comparator<? super T> comparator) {
        return (a, b) -> a == null && b == null ? 0 : a == null ? -1 : b == null ? 1
                : comparator == null ? 0 : comparator.compare(a, b);
    }

    static <T> Comparator<T> nullsLast(Comparator<? super T> comparator) {
        return (a, b) -> a == null && b == null ? 0 : a == null ? 1 : b == null ? -1
                : comparator == null ? 0 : comparator.compare(a, b);
    }

    static <T> Comparator<T> comparingInt(ToIntFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> Integer.compare(keyExtractor.applyAsInt(a), keyExtractor.applyAsInt(b));
    }

    static <T> Comparator<T> comparingLong(ToLongFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> Long.compare(keyExtractor.applyAsLong(a), keyExtractor.applyAsLong(b));
    }

    static <T> Comparator<T> comparingDouble(ToDoubleFunction<? super T> keyExtractor) {
        Objects.requireNonNull(keyExtractor);
        return (a, b) -> Double.compare(keyExtractor.applyAsDouble(a), keyExtractor.applyAsDouble(b));
    }
}
