package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.DoubleConsumer;
import java.util.function.DoublePredicate;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;

/** The sources of double streams. Each runs a plain loop in push and keeps a position for cursor. */
final class DoubleSources {
    private DoubleSources() {
    }

    abstract static class Source extends DoublePipe {
        @Override
        boolean inNaturalOrder() {
            return (ownCharacteristics() & Spliterator.SORTED) != 0 && comparator() == null;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED;
        }

        @Override
        void pushNone(DoubleReceiver r) {
            r.done();
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class OfArray extends Source {
        private final double[] items;
        private final int from;
        private final int to;
        private final int characteristics;

        OfArray(double[] items, int from, int to, int characteristics) {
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
        void push(DoubleReceiver r) {
            for (int i = from; i < to && r.take(items[i]); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(DoubleReceiver r) {
            return new ObjSources.Step(r::done) {
                private int i = from;

                @Override
                boolean advance() {
                    return i < to && r.take(items[i++]);
                }
            };
        }
    }

    /** DoubleStream.iterate, with the same order of calls as Stream.iterate. */
    static final class Iterate extends Source {
        private final double seed;
        private final DoublePredicate hasNext;
        private final DoubleUnaryOperator next;

        /** A null hasNext means the sequence never ends. */
        Iterate(double seed, DoublePredicate hasNext, DoubleUnaryOperator next) {
            this.seed = seed;
            this.hasNext = hasNext;
            this.next = next;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED | Spliterator.IMMUTABLE | Spliterator.NONNULL;
        }

        @Override
        void push(DoubleReceiver r) {
            double t = seed;
            if (hasNext == null) {
                while (r.take(t)) {
                    t = next.applyAsDouble(t);
                }
            } else {
                while (hasNext.test(t) && r.take(t)) {
                    t = next.applyAsDouble(t);
                }
            }
            r.done();
        }

        @Override
        Cursor cursor(DoubleReceiver r) {
            return new ObjSources.Step(r::done) {
                private boolean started;
                private double t;

                @Override
                boolean advance() {
                    if (started) {
                        t = next.applyAsDouble(t);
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
        private final DoubleSupplier supplier;
        /** How many values there are; negative for the endless stream of generate. */
        private final long size;

        Generate(DoubleSupplier supplier, long size) {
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
        void push(DoubleReceiver r) {
            // A negative count never reaches 0.
            for (long left = size; left != 0 && r.take(supplier.getAsDouble()); left--) {
            }
            r.done();
        }

        @Override
        Cursor cursor(DoubleReceiver r) {
            return new ObjSources.Step(r::done) {
                private long left = size;

                @Override
                boolean advance() {
                    if (left == 0) {
                        return false;
                    }
                    left--;
                    return r.take(supplier.getAsDouble());
                }
            };
        }
    }

    static final class Builder implements DoubleStream.Builder {
        private double[] items = new double[8];
        private int n;
        private boolean built;

        @Override
        public void accept(double t) {
            if (built) {
                throw new IllegalStateException();
            }
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2);
            }
            items[n++] = t;
        }

        @Override
        public DoubleStream build() {
            if (built) {
                throw new IllegalStateException();
            }
            built = true;
            return new OfArray(items, 0, n, n < 2 ? Pipe.VALUES : Spliterator.ORDERED | Spliterator.SUBSIZED);
        }
    }

    /** DoubleStream.concat, with the same use and close rules as Stream.concat. */
    static DoubleStream concat(DoubleStream a, DoubleStream b) {
        if (a instanceof DoublePipe pipe) {
            pipe.link();
        }
        if (b instanceof DoublePipe pipe) {
            pipe.link();
        }
        Concat c = new Concat(a, b);
        // Read once, here: a later change to an input does not show (probe ConcatParallelMode).
        c.state.parallel = a.isParallel() || b.isParallel();
        c.state.pastArraySize = Pipe.pastArraySize(a) || Pipe.pastArraySize(b);
        c.state.addHandler(a::close);
        c.state.addHandler(b::close);
        if (a instanceof DoublePipe pipe) {
            pipe.bindAsHalf();
        }
        if (b instanceof DoublePipe pipe) {
            pipe.bindAsHalf();
        }
        return c;
    }

    private static final class Concat extends Source {
        private final DoubleStream a;
        private final DoubleStream b;

        Concat(DoubleStream a, DoubleStream b) {
            this.a = a;
            this.b = b;
        }

        @Override
        long knownSize() {
            if (a instanceof DoublePipe pa && b instanceof DoublePipe pb) {
                long sa = pa.knownSize();
                long sb = pb.knownSize();
                return sa < 0 || sb < 0 ? -1 : sa + sb;
            }
            return -1;
        }

        // An outer concat asks the halves of an inner one again, as the JVM does.
        @Override
        void bindAsHalf() {
            if (a instanceof DoublePipe pipe) {
                pipe.bindAsHalf();
            }
            if (b instanceof DoublePipe pipe) {
                pipe.bindAsHalf();
            }
        }

        /** What both inputs report, less DISTINCT and SORTED. */
        @Override
        int ownCharacteristics() {
            return of(a) & of(b)
                    & (Spliterator.ORDERED | Spliterator.SUBSIZED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }

        private static int of(DoubleStream s) {
            return s instanceof DoublePipe pipe ? pipe.characteristics() : Spliterator.ORDERED;
        }

        @Override
        long estimate() {
            if (a instanceof DoublePipe pa && b instanceof DoublePipe pb) {
                long sum = pa.estimate() + pb.estimate();
                return sum < 0 ? Long.MAX_VALUE : sum;
            }
            return Long.MAX_VALUE;
        }

        /** Tells the gathering stages of both halves what reads them. */
        private void readHalves(DoubleStages.Forward forward) {
            if (a instanceof DoublePipe half) {
                half.readByConcat(forward);
            }
            if (b instanceof DoublePipe half) {
                half.readByConcat(forward);
            }
        }

        @Override
        void push(DoubleReceiver r) {
            DoubleStages.Forward forward = new DoubleStages.Forward(r, state);
            readHalves(forward);
            if (feed(a, forward)) {
                feed(b, forward);
            }
            r.done();
        }

        private static boolean feed(DoubleStream s, DoubleStages.Forward forward) {
            if (s instanceof DoublePipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                pipe.push(forward);
            } else {
                PrimitiveIterator.OfDouble it = s.iterator();
                while (it.hasNext() && forward.take(it.nextDouble())) {
                }
            }
            return !forward.stopped;
        }

        @Override
        Cursor cursor(DoubleReceiver r) {
            DoubleStages.Forward forward = new DoubleStages.Forward(r, state);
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
        private void drainHalf(DoubleStream s) {
            if (s instanceof DoublePipe pipe) {
                pipe.state.draining = state.draining && !pipe.state.shortCircuit;
            }
        }

        private static Cursor start(DoubleStream s, DoubleStages.Forward forward) {
            if (s instanceof DoublePipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                return pipe.cursor(forward);
            }
            PrimitiveIterator.OfDouble it = s.iterator();
            return () -> it.hasNext() && forward.take(it.nextDouble());
        }
    }

    /**
     * The elements of a spliterator, or of the one a supplier gives when the terminal operation
     * starts. A pipeline that cannot stop early takes them with forEachRemaining, and one that can
     * with tryAdvance, as on the JVM.
     */
    static final class OfSpliterator extends Source {
        private final Supplier<? extends Spliterator.OfDouble> supplier;
        private final int declared;
        private Spliterator.OfDouble spliterator;

        /** Either spliterator or supplier is null; characteristics decide whether SIZED counts. */
        OfSpliterator(Spliterator.OfDouble spliterator, Supplier<? extends Spliterator.OfDouble> supplier,
                int characteristics, boolean parallel) {
            this.spliterator = spliterator;
            this.supplier = supplier;
            this.declared = characteristics;
            state.parallel = parallel;
        }

        private Spliterator.OfDouble bind() {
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
        Comparator<? super Double> comparator() {
            return bind().getComparator();
        }

        @Override
        long estimate() {
            return bind().estimateSize();
        }

        @Override
        void forEachNull() {
            bind().forEachRemaining((DoubleConsumer) null);
        }

        /** A supplier is asked for its spliterator here, and the spliterator for its size. */
        @Override
        void bindAsHalf() {
            bind().estimateSize();
        }

        /** With no operation on it, the stream hands back the spliterator it was given. */
        @Override
        public Spliterator.OfDouble spliterator() {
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
        void push(DoubleReceiver r) {
            Spliterator.OfDouble s = bind();
            if (state.shortCircuit) {
                DoubleTaker taker = new DoubleTaker(r);
                while (s.tryAdvance(taker) && taker.more) {
                }
            } else {
                s.forEachRemaining((DoubleConsumer) item -> {
                    if (!r.take(item)) {
                        throw new IllegalStateException("a pipeline that cannot stop early refused an element");
                    }
                });
            }
            r.done();
        }

        @Override
        Cursor cursor(DoubleReceiver r) {
            return new ObjSources.Step(r::done) {
                private DoubleTaker taker;

                @Override
                boolean advance() {
                    if (taker == null) {
                        taker = new DoubleTaker(r);
                    }
                    return bind().tryAdvance(taker) && taker.more;
                }
            };
        }
    }

    /** Passes one value to a receiver and keeps whether the receiver wants more. */
    private static final class DoubleTaker implements DoubleConsumer {
        private final DoubleReceiver r;
        boolean more = true;

        DoubleTaker(DoubleReceiver r) {
            this.r = r;
        }

        @Override
        public void accept(double item) {
            more = r.take(item);
        }
    }

}
