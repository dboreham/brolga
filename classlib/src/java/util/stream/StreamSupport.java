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
 *  Changed by the brolgac project: renamed from TeaVM's TStreamSupport to java.util.stream.StreamSupport,
 *  and possibly edited since. classlib/imported.toml records the upstream file and commit.
 */
package java.util.stream;

import java.util.Objects;
import java.util.Spliterator;
import java.util.function.DoubleSupplier;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Streams over spliterators, built on this library's stream engine. A parallel stream reports
 * isParallel() and runs sequentially, as every pipeline here does.
 */
public final class StreamSupport {
    private StreamSupport() {
    }

    public static <T> Stream<T> stream(Spliterator<T> spliterator, boolean parallel) {
        return new ObjSources.OfSpliterator<>(spliterator, null, spliterator.characteristics(), parallel);
    }

    public static <T> Stream<T> stream(Supplier<? extends Spliterator<T>> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return new ObjSources.OfSpliterator<>(null, supplier, characteristics, parallel);
    }

    public static IntStream intStream(Spliterator.OfInt spliterator, boolean parallel) {
        return new IntSources.OfSpliterator(spliterator, null, spliterator.characteristics(), parallel);
    }

    public static IntStream intStream(Supplier<? extends Spliterator.OfInt> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return new IntSources.OfSpliterator(null, supplier, characteristics, parallel);
    }

    public static LongStream longStream(Spliterator.OfLong spliterator, boolean parallel) {
        return new LongSources.OfSpliterator(spliterator, null, spliterator.characteristics(), parallel);
    }

    public static LongStream longStream(Supplier<? extends Spliterator.OfLong> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return new LongSources.OfSpliterator(null, supplier, characteristics, parallel);
    }

    public static DoubleStream doubleStream(Spliterator.OfDouble spliterator, boolean parallel) {
        return new DoubleSources.OfSpliterator(spliterator, null, spliterator.characteristics(), parallel);
    }

    public static DoubleStream doubleStream(Supplier<? extends Spliterator.OfDouble> supplier, int characteristics,
            boolean parallel) {
        Objects.requireNonNull(supplier);
        return new DoubleSources.OfSpliterator(null, supplier, characteristics, parallel);
    }

    // The library's own sources of a known number of drawn values, for Random and
    // SplittableRandom (fixture RandomStreamCharacteristics).
    public static IntStream __jrtDrawnInts(IntSupplier draw, long size) {
        return new IntSources.Generate(draw, size);
    }

    public static LongStream __jrtDrawnLongs(LongSupplier draw, long size) {
        return new LongSources.Generate(draw, size);
    }

    public static DoubleStream __jrtDrawnDoubles(DoubleSupplier draw, long size) {
        return new DoubleSources.Generate(draw, size);
    }

    public static <T> Stream<T> __jrtDrawn(Supplier<? extends T> draw, long size) {
        return new ObjSources.Generate<>(draw, size);
    }
}
