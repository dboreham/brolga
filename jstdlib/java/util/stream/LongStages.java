package java.util.stream;

import java.util.Arrays;
import java.util.HashSet;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.BiConsumer;
import java.util.function.DoubleToLongFunction;
import java.util.function.IntToLongFunction;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongUnaryOperator;
import java.util.function.ToLongFunction;

/** The intermediate stages of long streams. Each works as its ObjStages namesake does. */
final class LongStages {
    private LongStages() {
    }

    /** A stage whose upstream is also a long stream. It only says how to wrap the next receiver. */
    abstract static class Stage extends LongPipe {
        final LongPipe up;

        Stage(LongPipe up) {
            super(up);
            this.up = up;
        }

        /** The receiver this stage puts in front of r. */
        abstract LongReceiver wrap(LongReceiver r);

        @Override
        void push(LongReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(LongReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class Filter extends Stage {
        private final LongPredicate predicate;

        Filter(LongPipe up, LongPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    return !predicate.test(item) || r.take(item);
                }

                @Override
                public boolean offer(long item) {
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
        private final LongUnaryOperator mapper;

        Map(LongPipe up, LongUnaryOperator mapper) {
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
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    return r.take(mapper.applyAsLong(item));
                }

                @Override
                public boolean offer(long item) {
                    return r.offer(mapper.applyAsLong(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class Peek extends Stage {
        private final LongConsumer action;

        Peek(LongPipe up, LongConsumer action) {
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
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    action.accept(item);
                    return r.take(item);
                }

                @Override
                public boolean offer(long item) {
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
        Distinct(LongPipe up) {
            super(up);
        }

        /** Keeps only ORDERED, as the JVM does for primitive streams. */
        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & Spliterator.ORDERED;
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            if ((up.characteristics() & Spliterator.DISTINCT) != 0) {
                return r;
            }
            HashSet<Long> seen = new HashSet<>();
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    return !seen.add(item) || r.take(item);
                }

                @Override
                public boolean offer(long item) {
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

        Sorted(LongPipe up) {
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
        void push(LongReceiver r) {
            if (isBarrier()) {
                requireArraySize(up);
            }
            super.push(r);
        }

        /** An iterator refuses at its first step, not when it is made. */
        @Override
        Cursor cursor(LongReceiver r) {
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
        void pushNone(LongReceiver r) {
            if (!isBarrier()) {
                up.pushNone(r);
                return;
            }
            requireArraySize(up);
            untaken = true;
            up.push(wrap(r));
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            if (!isBarrier()) {
                return r;
            }
            return new LongReceiver() {
                private long[] items = new long[16];
                private int n;

                @Override
                public boolean take(long item) {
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

        Limit(LongPipe up, long max) {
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
        void push(LongReceiver r) {
            if (max == 0) {
                up.pushNone(wrap(r));
            } else {
                up.push(wrap(r));
            }
        }

        /** limit(0) reads nothing from a source, so its one step only ends the stages. */
        @Override
        Cursor cursor(LongReceiver r) {
            if (max != 0) {
                return up.cursor(wrap(r));
            }
            LongReceiver sink = wrap(r);
            return () -> {
                up.pushNone(sink);
                return false;
            };
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                private long taken;

                @Override
                public boolean take(long item) {
                    if (taken == max) {
                        return false;
                    }
                    taken++;
                    return r.take(item) && taken < max;
                }

                @Override
                public boolean offer(long item) {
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

        Skip(LongPipe up, long n) {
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
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                private long skipped;

                @Override
                public boolean take(long item) {
                    if (skipped < n) {
                        skipped++;
                        return true;
                    }
                    return r.take(item);
                }

                @Override
                public boolean offer(long item) {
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
        private final LongPredicate predicate;

        TakeWhile(LongPipe up, LongPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                /** Set by offer only: take's caller does not come back after a false. */
                private boolean ended;

                @Override
                public boolean take(long item) {
                    return predicate.test(item) && r.take(item);
                }

                @Override
                public boolean offer(long item) {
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
        private final LongPredicate predicate;

        DropWhile(LongPipe up, LongPredicate predicate) {
            super(up);
            this.predicate = predicate;
        }

        @Override
        boolean inNaturalOrder() {
            return up.inNaturalOrder();
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            return new LongReceiver() {
                private boolean dropping = true;

                @Override
                public boolean take(long item) {
                    if (dropping && predicate.test(item)) {
                        return true;
                    }
                    dropping = false;
                    return r.take(item);
                }

                @Override
                public boolean offer(long item) {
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
        private final LongFunction<? extends LongStream> mapper;

        FlatMap(LongPipe up, LongFunction<? extends LongStream> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            Forward forward = new Forward(r, state);
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
                    LongStream inner = mapper.apply(item);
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
                public boolean offer(long item) {
                    if (!forward.stopped) {
                        return take(item);
                    }
                    LongStream inner = mapper.apply(item);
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

    /** A long stage over an object stream. It only says how to wrap the next receiver. */
    abstract static class FromObj<In> extends LongPipe {
        final ObjPipe<In> up;

        FromObj(ObjPipe<In> up) {
            super(up);
            this.up = up;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        abstract Receiver<In> wrap(LongReceiver r);

        @Override
        void push(LongReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(LongReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class MapFromObj<In> extends FromObj<In> {
        private final ToLongFunction<? super In> mapper;

        MapFromObj(ObjPipe<In> up, ToLongFunction<? super In> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }

        @Override
        Receiver<In> wrap(LongReceiver r) {
            return new Receiver<>() {
                @Override
                public boolean take(In item) {
                    return r.take(mapper.applyAsLong(item));
                }

                @Override
                public boolean offer(In item) {
                    return r.offer(mapper.applyAsLong(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }
    }

    static final class FlatMapFromObj<In> extends FromObj<In> {
        private final Function<? super In, ? extends LongStream> mapper;

        FlatMapFromObj(ObjPipe<In> up, Function<? super In, ? extends LongStream> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        Receiver<In> wrap(LongReceiver r) {
            Forward forward = new Forward(r, state);
            return new Receiver<>() {
                @Override
                public boolean take(In item) {
                    LongStream inner = mapper.apply(item);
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
                    LongStream inner = mapper.apply(item);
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

    /** Int to long: mapToLong, and asLongStream. The size carries through. */
    static final class MapFromInt extends LongPipe {
        private final int keeps;
        private final IntPipe up;
        private final IntToLongFunction mapper;

        MapFromInt(IntPipe up, IntToLongFunction mapper, int keeps) {
            super(up);
            this.up = up;
            this.mapper = mapper;
            this.keeps = keeps;
        }

        /** boxed, asLong and asDouble keep the order; a mapper's results have none. */
        @Override
        boolean inNaturalOrder() {
            return (keeps & Spliterator.SORTED) != 0 && up.inNaturalOrder();
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & keeps;
        }

        private IntReceiver wrap(LongReceiver r) {
            return new IntReceiver() {
                @Override
                public boolean take(int item) {
                    return r.take(mapper.applyAsLong(item));
                }

                @Override
                public boolean offer(int item) {
                    return r.offer(mapper.applyAsLong(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }

        @Override
        void push(LongReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(LongReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }
    }

    /** Double to long: mapToLong. The size carries through. */
    static final class MapFromDouble extends LongPipe {
        private final DoublePipe up;
        private final DoubleToLongFunction mapper;

        MapFromDouble(DoublePipe up, DoubleToLongFunction mapper) {
            super(up);
            this.up = up;
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        private DoubleReceiver wrap(LongReceiver r) {
            return new DoubleReceiver() {
                @Override
                public boolean take(double item) {
                    return r.take(mapper.applyAsLong(item));
                }

                @Override
                public boolean offer(double item) {
                    return r.offer(mapper.applyAsLong(item));
                }

                @Override
                public void done() {
                    r.done();
                }
            };
        }

        @Override
        void push(LongReceiver r) {
            up.push(wrap(r));
        }

        @Override
        void pushNone(LongReceiver r) {
            up.pushNone(wrap(r));
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return up.cursor(wrap(r));
        }

        @Override
        long knownSize() {
            return up.knownSize();
        }
    }

    /** ObjStages.MapMulti for long streams. */
    static final class MapMulti extends Stage {
        private final LongStream.LongMapMultiConsumer mapper;

        MapMulti(LongPipe up, LongStream.LongMapMultiConsumer mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        int ownCharacteristics() {
            return super.ownCharacteristics() & MAPPED;
        }

        @Override
        LongReceiver wrap(LongReceiver r) {
            Emitter emitter = new Emitter(r);
            return new LongReceiver() {
                @Override
                public boolean take(long item) {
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

    /** Stream.mapMultiToLong. */
    static final class MapMultiFromObj<In> extends FromObj<In> {
        private final BiConsumer<? super In, ? super LongConsumer> mapper;

        MapMultiFromObj(ObjPipe<In> up, BiConsumer<? super In, ? super LongConsumer> mapper) {
            super(up);
            this.mapper = mapper;
        }

        @Override
        Receiver<In> wrap(LongReceiver r) {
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
    static final class Forward extends Pipe.Forwarding implements LongReceiver {
        private final LongReceiver r;
        final PipeState reader;

        /** reader is the state of the pipeline the values are passed to. */
        Forward(LongReceiver r, PipeState reader) {
            this.r = r;
            this.reader = reader;
        }

        @Override
        public boolean take(long item) {
            if (r.take(item)) {
                return true;
            }
            stopped = true;
            return false;
        }

        @Override
        public boolean offer(long item) {
            return !stopped && take(item);
        }

        @Override
        public void done() {
        }
    }

    /** Takes nothing, for a nested stream read after the stages below have stopped. */
    private static final class Refusing implements LongReceiver {
        @Override
        public boolean take(long item) {
            return false;
        }

        @Override
        public void done() {
        }
    }

    /** The consumer a mapMulti mapper gets. It passes each value on as it is given one. */
    static final class Emitter implements LongConsumer {
        private final LongReceiver r;

        /** False once the stages behind want no more. The mapper's call still runs to its end. */
        boolean wanted = true;

        Emitter(LongReceiver r) {
            this.r = r;
        }

        @Override
        public void accept(long item) {
            if (!r.offer(item)) {
                wanted = false;
            }
        }
    }

    /** Runs a nested stream into forward as a terminal operation. Returns false if the downstream stopped. */
    static boolean feed(LongStream s, Forward forward) {
        if (s instanceof LongPipe pipe) {
            pipe.linkTerminal();
            pipe.readBy(forward.reader);
            pipe.push(forward);
        } else {
            PrimitiveIterator.OfLong it = s.iterator();
            while (it.hasNext() && forward.take(it.nextLong())) {
            }
        }
        return !forward.stopped;
    }
}
