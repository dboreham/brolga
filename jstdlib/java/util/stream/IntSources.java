package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

/** The sources of int streams. Each runs a plain loop in push and keeps a position for cursor. */
final class IntSources {
    private IntSources() {
    }

    abstract static class Source extends IntPipe {
        @Override
        boolean inNaturalOrder() {
            return (ownCharacteristics() & Spliterator.SORTED) != 0 && comparator() == null;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED;
        }

        @Override
        void pushNone(IntReceiver r) {
            r.done();
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    static final class OfArray extends Source {
        private final int[] items;
        private final int from;
        private final int to;
        private final int characteristics;

        OfArray(int[] items, int from, int to, int characteristics) {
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
        void push(IntReceiver r) {
            for (int i = from; i < to && r.take(items[i]); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private int i = from;

                @Override
                boolean advance() {
                    return i < to && r.take(items[i++]);
                }
            };
        }
    }

    /** range and rangeClosed: start up to but not including end, which may be Integer.MAX_VALUE + 1. */
    static final class Range extends Source {
        private final int start;
        private final long end;

        Range(int start, long end) {
            this.start = start;
            this.end = end;
            state.noteSize(end - start);
        }

        @Override
        int ownCharacteristics() {
            return start < end ? RANGE : Spliterator.SUBSIZED;
        }

        @Override
        long knownSize() {
            return Math.max(0, end - start);
        }

        @Override
        void push(IntReceiver r) {
            for (long i = start; i < end && r.take((int) i); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private long i = start;

                @Override
                boolean advance() {
                    return i < end && r.take((int) i++);
                }
            };
        }
    }

    /** chars and codePoints, read from the text when the terminal operation starts. */
    static final class Chars extends Source {
        private final CharSequence text;
        private final boolean codePoints;
        /** The length once the source was bound, or -1, and a builder's array then. */
        private int bound = -1;
        private char[] array;

        Chars(CharSequence text, boolean codePoints) {
            this.text = text;
            this.codePoints = codePoints;
        }

        @Override
        int ownCharacteristics() {
            if (!codePoints) {
                return Spliterator.ORDERED | Spliterator.SUBSIZED;
            }
            return text instanceof String ? Spliterator.ORDERED | Spliterator.IMMUTABLE : Spliterator.ORDERED;
        }

        /** The char count is the length; the code point count takes a traversal. */
        @Override
        long knownSize() {
            return codePoints ? -1 : length();
        }

        private int length() {
            return bound >= 0 ? bound : text.length();
        }

        // The JVM reads on in a builder's array, past a later setLength (fixture ConcatBinding).
        @Override
        void bindSource() {
            if (bound >= 0) {
                return;
            }
            if (text instanceof StringBuilder builder) {
                array = builder.__jrtBuffer();
                bound = builder.length();
            } else if (text instanceof StringBuffer buffer) {
                array = buffer.__jrtBuffer();
                bound = buffer.length();
            } else if (!codePoints) {
                bound = text.length();
            }
        }

        private int valueAt(int i, int length) {
            if (array != null) {
                return codePoints ? Character.codePointAt(array, i, length) : array[i];
            }
            return codePoints ? Character.codePointAt(text, i) : text.charAt(i);
        }

        @Override
        void push(IntReceiver r) {
            bindSource();
            int length = length();
            int i = 0;
            while (i < length) {
                int value = valueAt(i, length);
                i += codePoints ? Character.charCount(value) : 1;
                if (!r.take(value)) {
                    break;
                }
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private int i;

                @Override
                boolean advance() {
                    bindSource();
                    int length = length();
                    if (i >= length) {
                        return false;
                    }
                    int value = valueAt(i, length);
                    i += codePoints ? Character.charCount(value) : 1;
                    return r.take(value);
                }
            };
        }
    }

    /** The chars of a String, read through String.charAt rather than CharSequence. */
    static final class StringChars extends Source {
        private final String text;

        StringChars(String text) {
            this.text = text;
        }

        @Override
        int ownCharacteristics() {
            return VALUES;
        }

        @Override
        long knownSize() {
            return text.length();
        }

        @Override
        void push(IntReceiver r) {
            int length = text.length();
            for (int i = 0; i < length && r.take(text.charAt(i)); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private int i;

                @Override
                boolean advance() {
                    return i < text.length() && r.take(text.charAt(i++));
                }
            };
        }
    }

    /** The values of an iterator taken from the supplier when the terminal operation starts. */
    static final class OfIterator extends Source {
        private final Supplier<? extends PrimitiveIterator.OfInt> supplier;
        private final int characteristics;

        OfIterator(Supplier<? extends PrimitiveIterator.OfInt> supplier, int characteristics) {
            this.supplier = supplier;
            this.characteristics = characteristics;
        }

        @Override
        int ownCharacteristics() {
            return characteristics;
        }

        @Override
        void push(IntReceiver r) {
            PrimitiveIterator.OfInt it = supplier.get();
            while (it.hasNext() && r.take(it.nextInt())) {
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private PrimitiveIterator.OfInt it;

                @Override
                boolean advance() {
                    if (it == null) {
                        it = supplier.get();
                    }
                    return it.hasNext() && r.take(it.nextInt());
                }
            };
        }
    }

    /** IntStream.iterate, with the same order of calls as Stream.iterate. */
    static final class Iterate extends Source {
        private final int seed;
        private final IntPredicate hasNext;
        private final IntUnaryOperator next;

        /** A null hasNext means the sequence never ends. */
        Iterate(int seed, IntPredicate hasNext, IntUnaryOperator next) {
            this.seed = seed;
            this.hasNext = hasNext;
            this.next = next;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED | Spliterator.IMMUTABLE | Spliterator.NONNULL;
        }

        @Override
        void push(IntReceiver r) {
            int t = seed;
            if (hasNext == null) {
                while (r.take(t)) {
                    t = next.applyAsInt(t);
                }
            } else {
                while (hasNext.test(t) && r.take(t)) {
                    t = next.applyAsInt(t);
                }
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private boolean started;
                private int t;

                @Override
                boolean advance() {
                    if (started) {
                        t = next.applyAsInt(t);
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
        private final IntSupplier supplier;
        /** How many values there are; negative for the endless stream of generate. */
        private final long size;

        Generate(IntSupplier supplier, long size) {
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
        void push(IntReceiver r) {
            // A negative count never reaches 0.
            for (long left = size; left != 0 && r.take(supplier.getAsInt()); left--) {
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private long left = size;

                @Override
                boolean advance() {
                    if (left == 0) {
                        return false;
                    }
                    left--;
                    return r.take(supplier.getAsInt());
                }
            };
        }
    }

    static final class Builder implements IntStream.Builder {
        private int[] items = new int[8];
        private int n;
        private boolean built;

        @Override
        public void accept(int t) {
            if (built) {
                throw new IllegalStateException();
            }
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2);
            }
            items[n++] = t;
        }

        @Override
        public IntStream build() {
            if (built) {
                throw new IllegalStateException();
            }
            built = true;
            return new OfArray(items, 0, n, n < 2 ? Pipe.VALUES : Spliterator.ORDERED | Spliterator.SUBSIZED);
        }
    }

    /** IntStream.concat, with the same use and close rules as Stream.concat. */
    static IntStream concat(IntStream a, IntStream b) {
        if (a instanceof IntPipe pipe) {
            pipe.link();
        }
        if (b instanceof IntPipe pipe) {
            pipe.link();
        }
        Concat c = new Concat(a, b);
        // Read once, here: a later change to an input does not show (probe ConcatParallelMode).
        c.state.parallel = a.isParallel() || b.isParallel();
        c.state.pastArraySize = Pipe.pastArraySize(a) || Pipe.pastArraySize(b);
        c.state.addHandler(a::close);
        c.state.addHandler(b::close);
        if (a instanceof IntPipe pipe) {
            pipe.bindAsHalf();
        }
        if (b instanceof IntPipe pipe) {
            pipe.bindAsHalf();
        }
        return c;
    }

    private static final class Concat extends Source {
        private final IntStream a;
        private final IntStream b;

        Concat(IntStream a, IntStream b) {
            this.a = a;
            this.b = b;
        }

        @Override
        long knownSize() {
            if (a instanceof IntPipe pa && b instanceof IntPipe pb) {
                long sa = pa.knownSize();
                long sb = pb.knownSize();
                return sa < 0 || sb < 0 ? -1 : sa + sb;
            }
            return -1;
        }

        // An outer concat asks the halves of an inner one again, as the JVM does.
        @Override
        void bindAsHalf() {
            if (a instanceof IntPipe pipe) {
                pipe.bindAsHalf();
            }
            if (b instanceof IntPipe pipe) {
                pipe.bindAsHalf();
            }
        }

        /** What both inputs report, less DISTINCT and SORTED. */
        @Override
        int ownCharacteristics() {
            return of(a) & of(b)
                    & (Spliterator.ORDERED | Spliterator.SUBSIZED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }

        private static int of(IntStream s) {
            return s instanceof IntPipe pipe ? pipe.characteristics() : Spliterator.ORDERED;
        }

        @Override
        long estimate() {
            if (a instanceof IntPipe pa && b instanceof IntPipe pb) {
                long sum = pa.estimate() + pb.estimate();
                return sum < 0 ? Long.MAX_VALUE : sum;
            }
            return Long.MAX_VALUE;
        }

        /** Tells the gathering stages of both halves what reads them. */
        private void readHalves(IntStages.Forward forward) {
            if (a instanceof IntPipe half) {
                half.readByConcat(forward);
            }
            if (b instanceof IntPipe half) {
                half.readByConcat(forward);
            }
        }

        @Override
        void push(IntReceiver r) {
            IntStages.Forward forward = new IntStages.Forward(r, state);
            readHalves(forward);
            if (feed(a, forward)) {
                feed(b, forward);
            }
            r.done();
        }

        private static boolean feed(IntStream s, IntStages.Forward forward) {
            if (s instanceof IntPipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                pipe.push(forward);
            } else {
                PrimitiveIterator.OfInt it = s.iterator();
                while (it.hasNext() && forward.take(it.nextInt())) {
                }
            }
            return !forward.stopped;
        }

        @Override
        Cursor cursor(IntReceiver r) {
            IntStages.Forward forward = new IntStages.Forward(r, state);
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
        private void drainHalf(IntStream s) {
            if (s instanceof IntPipe pipe) {
                pipe.state.draining = state.draining && !pipe.state.shortCircuit;
            }
        }

        private static Cursor start(IntStream s, IntStages.Forward forward) {
            if (s instanceof IntPipe pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                return pipe.cursor(forward);
            }
            PrimitiveIterator.OfInt it = s.iterator();
            return () -> it.hasNext() && forward.take(it.nextInt());
        }
    }

    /**
     * The elements of a spliterator, or of the one a supplier gives when the terminal operation
     * starts. A pipeline that cannot stop early takes them with forEachRemaining, and one that can
     * with tryAdvance, as on the JVM.
     */
    static final class OfSpliterator extends Source {
        private final Supplier<? extends Spliterator.OfInt> supplier;
        private final int declared;
        private Spliterator.OfInt spliterator;

        /** Either spliterator or supplier is null; characteristics decide whether SIZED counts. */
        OfSpliterator(Spliterator.OfInt spliterator, Supplier<? extends Spliterator.OfInt> supplier,
                int characteristics, boolean parallel) {
            this.spliterator = spliterator;
            this.supplier = supplier;
            this.declared = characteristics;
            state.parallel = parallel;
        }

        private Spliterator.OfInt bind() {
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
        Comparator<? super Integer> comparator() {
            return bind().getComparator();
        }

        @Override
        long estimate() {
            return bind().estimateSize();
        }

        @Override
        void forEachNull() {
            bind().forEachRemaining((IntConsumer) null);
        }

        /** A supplier is asked for its spliterator here, and the spliterator for its size. */
        @Override
        void bindAsHalf() {
            bind().estimateSize();
        }

        /** With no operation on it, the stream hands back the spliterator it was given. */
        @Override
        public Spliterator.OfInt spliterator() {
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
        void push(IntReceiver r) {
            Spliterator.OfInt s = bind();
            if (state.shortCircuit) {
                IntTaker taker = new IntTaker(r);
                while (s.tryAdvance(taker) && taker.more) {
                }
            } else {
                s.forEachRemaining((IntConsumer) item -> {
                    if (!r.take(item)) {
                        throw new IllegalStateException("a pipeline that cannot stop early refused an element");
                    }
                });
            }
            r.done();
        }

        @Override
        Cursor cursor(IntReceiver r) {
            return new ObjSources.Step(r::done) {
                private IntTaker taker;

                @Override
                boolean advance() {
                    if (taker == null) {
                        taker = new IntTaker(r);
                    }
                    return bind().tryAdvance(taker) && taker.more;
                }
            };
        }
    }

    /** Passes one value to a receiver and keeps whether the receiver wants more. */
    private static final class IntTaker implements IntConsumer {
        private final IntReceiver r;
        boolean more = true;

        IntTaker(IntReceiver r) {
            this.r = r;
        }

        @Override
        public void accept(int item) {
            more = r.take(item);
        }
    }

}
