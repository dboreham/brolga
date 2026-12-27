package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.LongConsumer;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.LongUnaryOperator;
import java.util.function.Supplier;

/** The sources of long streams. Each runs a plain loop in push and keeps a position for cursor. */
final class LongSources {
    private LongSources() {
    }

    abstract static class Source extends LongPipe {
        @Override
        boolean inNaturalOrder() {
            return (ownCharacteristics() & Spliterator.SORTED) != 0 && comparator() == null;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED;
        }

        @Override
        void pushNone(LongReceiver r) {
            r.done();
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class OfArray extends Source {
        private final long[] items;
        private final int from;
        private final int to;
        private final int characteristics;

        OfArray(long[] items, int from, int to, int characteristics) {
            this.items = items;
            this.from = from;
            this.to = to;
            this.characteristics = characteristics;
        }

        @Override
        int ownCharacteristics() {
            return characteristics;
        }

        @Override
        long knownSize() {
            return to - from;
        }

        @Override
        void push(LongReceiver r) {
            for (int i = from; i < to && r.take(items[i]); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return new ObjSources.Step(r::done) {
                private int i = from;

                @Override
                boolean advance() {
                    return i < to && r.take(items[i++]);
                }
            };
        }
    }

    /**
     * range and rangeClosed: start through last, both included, never empty. When the count does
     * not fit in a long, the size is unknown, so count() traverses as on the JVM.
     */
    static final class Range extends Source {
        private final long start;
        private final long last;

        Range(long start, long last) {
            this.start = start;
            this.last = last;
            state.noteSize(last - start + 1);
        }

        /** A range too long to count reports neither DISTINCT nor SORTED, as on the JVM. */
        @Override
        int ownCharacteristics() {
            return knownSize() < 0 ? RANGE & ~(Spliterator.DISTINCT | Spliterator.SORTED) : RANGE;
        }

        @Override
        long knownSize() {
            long size = last - start + 1;
            return size > 0 ? size : -1;
        }

        @Override
        void push(LongReceiver r) {
            for (long i = start; r.take(i) && i != last; i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return new ObjSources.Step(r::done) {
                private long i = start;
                private boolean ended;

                @Override
                boolean advance() {
                    if (ended) {
                        return false;
                    }
                    ended = i == last;
                    return r.take(i++);
                }
            };
        }
    }

    /** LongStream.iterate, with the same order of calls as Stream.iterate. */
    static final class Iterate extends Source {
        private final long seed;
        private final LongPredicate hasNext;
        private final LongUnaryOperator next;

        /** A null hasNext means the sequence never ends. */
        Iterate(long seed, LongPredicate hasNext, LongUnaryOperator next) {
            this.seed = seed;
            this.hasNext = hasNext;
            this.next = next;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED | Spliterator.IMMUTABLE | Spliterator.NONNULL;
        }

        @Override
        void push(LongReceiver r) {
            long t = seed;
            if (hasNext == null) {
                while (r.take(t)) {
                    t = next.applyAsLong(t);
                }
            } else {
                while (hasNext.test(t) && r.take(t)) {
                    t = next.applyAsLong(t);
                }
            }
            r.done();
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return new ObjSources.Step(r::done) {
                private boolean started;
                private long t;

                @Override
                boolean advance() {
                    if (started) {
                        t = next.applyAsLong(t);
                    } else {
                        started = true;
                        t = seed;
                    }
                    return (hasNext == null || hasNext.test(t)) && r.take(t);
                }
            };
        }
    }

    /**
     * generate, and the streams that random generators report a size for (fixture
     * RandomStreamCharacteristics).
     */
    static final class Generate extends Source {
        private final LongSupplier supplier;
        /** How many values there are; negative for the endless stream of generate. */
        private final long size;

        Generate(LongSupplier supplier, long size) {
            this.supplier = supplier;
            this.size = size;
            state.noteSize(size);
        }

        @Override
        int ownCharacteristics() {
            return size < 0 ? Spliterator.IMMUTABLE
                    : Spliterator.IMMUTABLE | Spliterator.NONNULL | Spliterator.SUBSIZED;
        }

        @Override
        long knownSize() {
            return size;
        }

        @Override
        void push(LongReceiver r) {
            // A negative count never reaches 0.
            for (long left = size; left != 0 && r.take(supplier.getAsLong()); left--) {
            }
            r.done();
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return new ObjSources.Step(r::done) {
                private long left = size;

                @Override
                boolean advance() {
                    if (left == 0) {
                        return false;
                    }
                    left--;
                    return r.take(supplier.getAsLong());
                }
            };
        }
    }

    static final class Builder implements LongStream.Builder {
        private long[] items = new long[8];
        private int n;
        private boolean built;

        @Override
        public void accept(long t) {
            if (built) {
                throw new IllegalStateException();
            }
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2);
            }
            items[n++] = t;
        }

        @Override
        public LongStream build() {
            if (built) {
                throw new IllegalStateException();
            }
            built = true;
            return new OfArray(items, 0, n, n < 2 ? Pipe.VALUES : Spliterator.ORDERED | Spliterator.SUBSIZED);
        }
    }

    /** LongStream.concat, with the same use and close rules as Stream.concat. */
    static LongStream concat(LongStream a, LongStream b) {
        if (a instanceof LongPipe pipe) {
            pipe.link();
        }
        if (b instanceof LongPipe pipe) {
            pipe.link();
        }
        Concat c = new Concat(a, b);
        // Read once, here: a later change to an input does not show (probe ConcatParallelMode).
        c.state.parallel = a.isParallel() || b.isParallel();
        c.state.pastArraySize = Pipe.pastArraySize(a) || Pipe.pastArraySize(b);
        c.state.addHandler(a::close);
        c.state.addHandler(b::close);
        if (a instanceof LongPipe pipe) {
            pipe.bindAsHalf();
        }
        if (b instanceof LongPipe pipe) {
            pipe.bindAsHalf();
        }
        return c;
    }

    private static final class Concat extends Source {
        private final LongStream a;
        private final LongStream b;

        Concat(LongStream a, LongStream b) {
            this.a = a;
            this.b = b;
        }

        @Override
        long knownSize() {
            if (a instanceof LongPipe pa && b instanceof LongPipe pb) {
                long sa = pa.knownSize();
                long sb = pb.knownSize();
                return sa < 0 || sb < 0 ? -1 : sa + sb;
            }
            return -1;
        }

        // An outer concat asks the halves of an inner one again, as the JVM does.
        @Override
        void bindAsHalf() {
            if (a instanceof LongPipe pipe) {
                pipe.bindAsHalf();
            }
            if (b instanceof LongPipe pipe) {
                pipe.bindAsHalf();
            }
        }

        /** What both inputs report, less DISTINCT and SORTED. */
        @Override
        int ownCharacteristics() {
            return of(a) & of(b)
                    & (Spliterator.ORDERED | Spliterator.SUBSIZED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }

        private static int of(LongStream s) {
            return s instanceof LongPipe pipe ? pipe.characteristics() : Spliterator.ORDERED;
        }

        @Override
        long estimate() {
            if (a instanceof LongPipe pa && b instanceof LongPipe pb) {
                long sum = pa.estimate() + pb.estimate();
                return sum < 0 ? Long.MAX_VALUE : sum;
            }
            return Long.MAX_VALUE;
        }

        /** Tells the gathering stages of both halves what reads them. */
        private void readHalves(LongStages.Forward forward) {
            if (a instanceof LongPipe half) {
                half.readByConcat(forward);
            }
            if (b instanceof LongPipe half) {
                half.readByConcat(forward);
            }
        }

        @Override
        void push(LongReceiver r) {
            LongStages.Forward forward = new LongStages.Forward(r, state);
            readHalves(forward);
            if (feed(a, forward)) {
                feed(b, forward);
            }
            r.done();
        }

        private static boolean feed(LongStream s, LongStages.Forward forward) {
            if (s instanceof LongPipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                pipe.push(forward);
            } else {
                PrimitiveIterator.OfLong it = s.iterator();
                while (it.hasNext() && forward.take(it.nextLong())) {
                }
            }
            return !forward.stopped;
        }

        @Override
        Cursor cursor(LongReceiver r) {
            LongStages.Forward forward = new LongStages.Forward(r, state);
            readHalves(forward);
            return new Cursor() {
                private Cursor current = start(a, forward);
                private boolean second;
                private boolean ended;

                /**
                 * The step that ends a feeds nothing more, so the reader takes what a gave as it
                 * ended before b is opened, and what b gave before the stages after finish.
                 */
                @Override
                public boolean step() {
                    if (!ended) {
                        drainHalf(second ? b : a);
                        if (current.step()) {
                            return true;
                        }
                        if (second || forward.stopped) {
                            ended = true;
                            return true;
                        }
                        second = true;
                        current = () -> (current = start(b, forward)).step();
                        return true;
                    }
                    r.done();
                    return false;
                }
            };
        }

        /** A forEachRemaining of the joined stream is one of the half being read. */
        private void drainHalf(LongStream s) {
            if (s instanceof LongPipe pipe) {
                pipe.state.draining = state.draining && !pipe.state.shortCircuit;
            }
        }

        private static Cursor start(LongStream s, LongStages.Forward forward) {
            if (s instanceof LongPipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                return pipe.cursor(forward);
            }
            PrimitiveIterator.OfLong it = s.iterator();
            return () -> it.hasNext() && forward.take(it.nextLong());
        }
    }

    /**
     * The elements of a spliterator, or of the one a supplier gives when the terminal operation
     * starts. A pipeline that cannot stop early takes them with forEachRemaining, and one that can
     * with tryAdvance, as on the JVM.
     */
    static final class OfSpliterator extends Source {
        private final Supplier<? extends Spliterator.OfLong> supplier;
        private final int declared;
        private Spliterator.OfLong spliterator;

        /** Either spliterator or supplier is null; characteristics decide whether SIZED counts. */
        OfSpliterator(Spliterator.OfLong spliterator, Supplier<? extends Spliterator.OfLong> supplier,
                int characteristics, boolean parallel) {
            this.spliterator = spliterator;
            this.supplier = supplier;
            this.declared = characteristics;
            state.parallel = parallel;
        }

        private Spliterator.OfLong bind() {
            if (spliterator == null) {
                spliterator = supplier.get();
            }
            return spliterator;
        }

        /** The supplier form goes by the declared bit alone (fixture StreamStageOrder). */
        @Override
        boolean inNaturalOrder() {
            return supplier != null ? (declared & Spliterator.SORTED) != 0 : super.inNaturalOrder();
        }

        @Override
        int ownCharacteristics() {
            int c = supplier == null ? declared : bind().characteristics();
            return c & ~Spliterator.SIZED;
        }

        @Override
        Comparator<? super Long> comparator() {
            return bind().getComparator();
        }

        @Override
        long estimate() {
            return bind().estimateSize();
        }

        @Override
        void forEachNull() {
            bind().forEachRemaining((LongConsumer) null);
        }

        /** A supplier is asked for its spliterator here, and the spliterator for its size. */
        @Override
        void bindAsHalf() {
            bind().estimateSize();
        }

        /** With no operation on it, the stream hands back the spliterator it was given. */
        @Override
        public Spliterator.OfLong spliterator() {
            if (supplier != null || unorderedChanged()) {
                return super.spliterator();
            }
            linkTerminal();
            return spliterator;
        }

        @Override
        long knownSize() {
            return (declared & Spliterator.SIZED) != 0 ? bind().getExactSizeIfKnown() : -1;
        }

        @Override
        void push(LongReceiver r) {
            Spliterator.OfLong s = bind();
            if (state.shortCircuit) {
                LongTaker taker = new LongTaker(r);
                while (s.tryAdvance(taker) && taker.more) {
                }
            } else {
                s.forEachRemaining((LongConsumer) item -> {
                    if (!r.take(item)) {
                        throw new IllegalStateException("a pipeline that cannot stop early refused an element");
                    }
                });
            }
            r.done();
        }

        @Override
        Cursor cursor(LongReceiver r) {
            return new ObjSources.Step(r::done) {
                private LongTaker taker;

                @Override
                boolean advance() {
                    if (taker == null) {
                        taker = new LongTaker(r);
                    }
                    return bind().tryAdvance(taker) && taker.more;
                }
            };
        }
    }

    /** Passes one value to a receiver and keeps whether the receiver wants more. */
    private static final class LongTaker implements LongConsumer {
        private final LongReceiver r;
        boolean more = true;

        LongTaker(LongReceiver r) {
            this.r = r;
        }

        @Override
        public void accept(long item) {
            more = r.take(item);
        }
    }

}
