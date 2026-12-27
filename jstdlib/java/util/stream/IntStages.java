package java.util.stream;

import java.util.Arrays;
import java.util.HashSet;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.DoubleToIntFunction;
import java.util.function.LongToIntFunction;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import java.util.function.ToIntFunction;

/** The intermediate stages of int streams. Each works as its ObjStages namesake does. */
final class IntStages {
    private IntStages() {
    }

    /** A stage whose upstream is also an int stream. It only says how to wrap the next receiver. */
    abstract static class Stage extends IntPipe {
        final IntPipe up;

        Stage(IntPipe up) {
            super(up);
            this.up = up;
        }

        /** The receiver this stage puts in front of r. */
        abstract IntReceiver wrap(IntReceiver r);

        @Override
        void push(IntReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(IntReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class Filter extends Stage {
        private final IntPredicate predicate;

        Filter(IntPipe up, IntPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    return !predicate.test(item) || r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    return !predicate.test(item) || r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Map extends Stage {
        private final IntUnaryOperator mapper;

        Map(IntPipe up, IntUnaryOperator mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    return r.take(mapper.applyAsInt(item));
                }

                @Override
                public boolean offer(int item) {
                    return r.offer(mapper.applyAsInt(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Peek extends Stage {
        private final IntConsumer action;

        Peek(IntPipe up, IntConsumer action) {
            super(up);
            this.action = action;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    action.accept(item);
                    return r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    action.accept(item);
                    return r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Distinct extends Stage {
        Distinct(IntPipe up) {
            super(up);
        }

        /** Keeps only ORDERED, as the JVM does for primitive streams. */
        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & Spliterator.ORDERED;
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            if ((up.characteristics() & Spliterator.DISTINCT) != 0) {
                return r;
            }
            HashSet<Integer> seen = new HashSet<>();
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    return !seen.add(item) || r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    return !seen.add(item) || r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Sorted extends Stage {
        /** Nothing below takes an element. The input is still read and sorted. */
        private boolean untaken;

        Sorted(IntPipe up) {
            super(up);
        }

        /** A sort of values already in natural order passes them on, as on the JVM. */
        @Override
        boolean isBarrier() {
            return !up.inNaturalOrder();
        }

        @Override
        boolean inNaturalOrder() {
            return true;
        }

        @Override
        int ownCharacteristics() {
            int kept = super.ownCharacteristics() & (Spliterator.DISTINCT | Spliterator.SUBSIZED);
            return kept | Spliterator.ORDERED | Spliterator.SORTED;
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }

        @Override
        void push(IntReceiver r) {
            if (isBarrier()) {
                requireArraySize(up);
            }
            super.push(r);
        }

        /** An iterator refuses at its first step, not when it is made. */
        @Override
        Cursor cursor(IntReceiver r) {
            Cursor cursor = super.cursor(r);
            if (!(isBarrier())) {
                return cursor;
            }
            return () -> {
                requireArraySize(up);
                return cursor.step();
            };
        }

        @Override
        void pushNone(IntReceiver r) {
            if (!isBarrier()) {
                up.pushNone(r);
                return;
            }
            requireArraySize(up);
            untaken = true;
            up.push(wrap(r));
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            if (!isBarrier()) {
                return r;
            }
            return new IntReceiver() {
                private int[] items = new int[16];
                private int n;

                @Override
                public boolean take(int item) {
                    if (n == items.length) {
                        items = Arrays.copyOf(items, n * 2);
                    }
                    items[n++] = item;
                    return true;
                }

                @Override
                public void done() {
                    Arrays.sort(items, 0, n);
                    int count = untaken ? 0 : n;
                    // Each goes once, also when an iterator ends the source again after a throw.
                    n = 0;
                    for (int i = 0; i < count && r.take(items[i]); i++) {
                    }
                    r.done();
                }
            };
        }
    }

    static final class Limit extends Stage {
        private final long max;

        Limit(IntPipe up, long max) {
            super(up);
            this.max = max;
        }

        @Override
        boolean isLimitZero() {
            return max == 0;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        long knownSize() {
            return limitedSize(up.knownSize(), max);
        }

        @Override
        void push(IntReceiver r) {
            if (max == 0) {
                up.pushNone(wrap(r));
            } else {
                up.push(wrap(r));
            }
        }

        /** limit(0) reads nothing from a source, so its one step only ends the stages. */
        @Override
        Cursor cursor(IntReceiver r) {
            if (max != 0) {
                return up.cursor(wrap(r));
            }
            IntReceiver sink = wrap(r);
            return () -> {
                up.pushNone(sink);
                return false;
            };
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                private long taken;

                @Override
                public boolean take(int item) {
                    if (taken == max) {
                        return false;
                    }
                    taken++;
                    return r.take(item) && taken < max;
                }

                @Override
                public boolean offer(int item) {
                    if (taken == max) {
                        return false;
                    }
                    taken++;
                    return r.offer(item) && taken < max;
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Skip extends Stage {
        private final long n;

        Skip(IntPipe up, long n) {
            super(up);
            this.n = n;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        long knownSize() {
            return skippedSize(up.knownSize(), n);
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                private long skipped;

                @Override
                public boolean take(int item) {
                    if (skipped < n) {
                        skipped++;
                        return true;
                    }
                    return r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    if (skipped < n) {
                        skipped++;
                        return true;
                    }
                    return r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class TakeWhile extends Stage {
        private final IntPredicate predicate;

        TakeWhile(IntPipe up, IntPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                /** Set by offer only: take's caller does not come back after a false. */
                private boolean ended;

                @Override
                public boolean take(int item) {
                    return predicate.test(item) && r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    if (ended || !predicate.test(item)) {
                        ended = true;
                        return false;
                    }
                    return r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class DropWhile extends Stage {
        private final IntPredicate predicate;

        DropWhile(IntPipe up, IntPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            return new IntReceiver() {
                private boolean dropping = true;

                @Override
                public boolean take(int item) {
                    if (dropping && predicate.test(item)) {
                        return true;
                    }
                    dropping = false;
                    return r.take(item);
                }

                @Override
                public boolean offer(int item) {
                    if (dropping && predicate.test(item)) {
                        return true;
                    }
                    dropping = false;
                    return r.offer(item);
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class FlatMap extends Stage {
        private final IntFunction<? extends IntStream> mapper;

        FlatMap(IntPipe up, IntFunction<? extends IntStream> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            Forward forward = new Forward(r, state);
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    IntStream inner = mapper.apply(item);
                    if (inner == null) {
                        return true;
                    }
                    try {
                        return feed(inner, forward);
                    } finally {
                        inner.close();
                    }
                }

                @Override
                public boolean offer(int item) {
                    if (!forward.stopped) {
                        return take(item);
                    }
                    IntStream inner = mapper.apply(item);
                    if (inner != null) {
                        try {
                            feed(inner, new Forward(new Refusing(), state));
                        } finally {
                            inner.close();
                        }
                    }
                    return false;
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    /** An int stage over an object stream. It only says how to wrap the next receiver. */
    abstract static class FromObj<In> extends IntPipe {
        final ObjPipe<In> up;

        FromObj(ObjPipe<In> up) {
            super(up);
            this.up = up;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        abstract Receiver<In> wrap(IntReceiver r);

        @Override
        void push(IntReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(IntReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class MapFromObj<In> extends FromObj<In> {
        private final ToIntFunction<? super In> mapper;

        MapFromObj(ObjPipe<In> up, ToIntFunction<? super In> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }

        @Override
        Receiver<In> wrap(IntReceiver r) {
            return new Receiver<>() {
                @Override
                public boolean take(In item) {
                    return r.take(mapper.applyAsInt(item));
                }

                @Override
                public boolean offer(In item) {
                    return r.offer(mapper.applyAsInt(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class FlatMapFromObj<In> extends FromObj<In> {
        private final Function<? super In, ? extends IntStream> mapper;

        FlatMapFromObj(ObjPipe<In> up, Function<? super In, ? extends IntStream> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        Receiver<In> wrap(IntReceiver r) {
            Forward forward = new Forward(r, state);
            return new Receiver<>() {
                @Override
                public boolean take(In item) {
                    IntStream inner = mapper.apply(item);
                    if (inner == null) {
                        return true;
                    }
                    try {
                        return feed(inner, forward);
                    } finally {
                        inner.close();
                    }
                }

                @Override
                public boolean offer(In item) {
                    if (!forward.stopped) {
                        return take(item);
                    }
                    IntStream inner = mapper.apply(item);
                    if (inner != null) {
                        try {
                            feed(inner, new Forward(new Refusing(), state));
                        } finally {
                            inner.close();
                        }
                    }
                    return false;
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    /** Long to int: mapToInt. The size carries through. */
    static final class MapFromLong extends IntPipe {
        private final LongPipe up;
        private final LongToIntFunction mapper;

        MapFromLong(LongPipe up, LongToIntFunction mapper) {
            super(up);
            this.up = up;
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        private LongReceiver wrap(IntReceiver r) {
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    return r.take(mapper.applyAsInt(item));
                }

                @Override
                public boolean offer(long item) {
                    return r.offer(mapper.applyAsInt(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }

        @Override
        void push(IntReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(IntReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }
    }

    /** Double to int: mapToInt. The size carries through. */
    static final class MapFromDouble extends IntPipe {
        private final DoublePipe up;
        private final DoubleToIntFunction mapper;

        MapFromDouble(DoublePipe up, DoubleToIntFunction mapper) {
            super(up);
            this.up = up;
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        private DoubleReceiver wrap(IntReceiver r) {
            return new DoubleReceiver() {
                @Override
                public boolean take(double item) {
                    return r.take(mapper.applyAsInt(item));
                }

                @Override
                public boolean offer(double item) {
                    return r.offer(mapper.applyAsInt(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }

        @Override
        void push(IntReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(IntReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }
    }

    /** ObjStages.MapMulti for int streams. */
    static final class MapMulti extends Stage {
        private final IntStream.IntMapMultiConsumer mapper;

        MapMulti(IntPipe up, IntStream.IntMapMultiConsumer mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        @Override
        IntReceiver wrap(IntReceiver r) {
            Emitter emitter = new Emitter(r);
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    mapper.accept(item, emitter);
                    return emitter.wanted;
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    /** Stream.mapMultiToInt. */
    static final class MapMultiFromObj<In> extends FromObj<In> {
        private final BiConsumer<? super In, ? super IntConsumer> mapper;

        MapMultiFromObj(ObjPipe<In> up, BiConsumer<? super In, ? super IntConsumer> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        Receiver<In> wrap(IntReceiver r) {
            Emitter emitter = new Emitter(r);
            return new Receiver<>() {
                @Override
                public boolean take(In item) {
                    mapper.accept(item, emitter);
                    return emitter.wanted;
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    /** Passes values of a nested stream on, without passing on its done(). */
    static final class Forward extends Pipe.Forwarding implements IntReceiver {
        private final IntReceiver r;
        final PipeState reader;

        /** reader is the state of the pipeline the values are passed to. */
        Forward(IntReceiver r, PipeState reader) {
            this.r = r;
            this.reader = reader;
        }

        @Override
        public boolean take(int item) {
            if (r.take(item)) {
                return true;
            }
            stopped = true;
            return false;
        }

        @Override
        public boolean offer(int item) {
            return !stopped && take(item);
        }

        @Override
        public void done() {
        }
    }

    /** Takes nothing, for a nested stream read after the stages below have stopped. */
    private static final class Refusing implements IntReceiver {
        @Override
        public boolean take(int item) {
            return false;
        }

        @Override
        public void done() {
        }
    }

    /** The consumer a mapMulti mapper gets. It passes each value on as it is given one. */
    static final class Emitter implements IntConsumer {
        private final IntReceiver r;

        /** False once the stages behind want no more. The mapper's call still runs to its end. */
        boolean wanted = true;

        Emitter(IntReceiver r) {
            this.r = r;
        }

        @Override
        public void accept(int item) {
            if (!r.offer(item)) {
                wanted = false;
            }
        }
    }

    /** Runs a nested stream into forward as a terminal operation. Returns false if the downstream stopped. */
    static boolean feed(IntStream s, Forward forward) {
        if (s instanceof IntPipe pipe) {
            pipe.linkTerminal();
            pipe.readBy(forward.reader);
            pipe.push(forward);
        } else {
            PrimitiveIterator.OfInt it = s.iterator();
            while (it.hasNext() && forward.take(it.nextInt())) {
            }
        }
        return !forward.stopped;
    }
}
