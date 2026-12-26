package java.util.stream;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** The sources of object streams. Each runs a plain loop in push and keeps a position for cursor. */
final class ObjSources {
    private ObjSources() {
    }

    abstract static class Source<T> extends ObjPipe<T> {
        @Override
        boolean inNaturalOrder() {
            return (ownCharacteristics() & Spliterator.SORTED) != 0 && comparator() == null;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED;
        }

        @Override
        void pushNone(Receiver<? super T> r) {
            r.done();
        }

        @Override
        long knownSize() {
            return -1;
        }
    }

    /**
     * A cursor that runs {@code done}, the receiver's done(), once advance reports the end, in the
     * step after: the reader takes the last values before a finisher runs (fixture StreamStageOrder).
     */
    abstract static class Step implements Cursor {
        private final Runnable done;
        private boolean ended;

        Step(Runnable done) {
            this.done = done;
        }

        /** Feeds one element. False when there was none, or the receiver wants no more. */
        abstract boolean advance();

        @Override
        public final boolean step() {
            if (!ended) {
                if (!advance()) {
                    ended = true;
                }
                return true;
            }
            done.run();
            return false;
        }
    }

    /** An array range. Elements are read at traversal, so later writes to the array show. */
    static final class OfArray<T> extends Source<T> {
        private final Object[] items;
        private final int from;
        private final int to;
        private final int characteristics;

        OfArray(Object[] items, int from, int to, int characteristics) {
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
        @SuppressWarnings("unchecked")
        void push(Receiver<? super T> r) {
            for (int i = from; i < to && r.take((T) items[i]); i++) {
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private int i = from;

                @Override
                @SuppressWarnings("unchecked")
                boolean advance() {
                    return i < to && r.take((T) items[i++]);
                }
            };
        }
    }

    /**
     * An ArrayList, bound when the terminal operation starts. It walks the backing array up to the
     * size it had then. A change to the list throws ConcurrentModificationException: after every
     * element when the pipeline can stop early, otherwise once after the last element. That is when
     * the JVM throws it.
     */
    static final class OfArrayList<T> extends Source<T> {
        private final ArrayList<T> list;

        OfArrayList(ArrayList<T> list) {
            this.list = list;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED | Spliterator.SUBSIZED;
        }

        @Override
        long knownSize() {
            return list.__jrtSize();
        }

        @Override
        @SuppressWarnings("unchecked")
        void push(Receiver<? super T> r) {
            Object[] items = list.__jrtArray();
            int size = list.__jrtSize();
            int expected = list.__jrtModCount();
            boolean eager = state.shortCircuit;
            for (int i = 0; i < size; i++) {
                boolean more = r.take((T) items[i]);
                if (eager) {
                    check(expected);
                }
                if (!more) {
                    break;
                }
            }
            check(expected);
            r.done();
        }

        private void check(int expected) {
            if (list.__jrtModCount() != expected) {
                throw new ConcurrentModificationException();
            }
        }

        /** Iteration counts as able to stop early, so it checks after every element. */
        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private Object[] items;
                private int size;
                private int expected;
                private int i;
                private boolean unchecked;

                @Override
                @SuppressWarnings("unchecked")
                boolean advance() {
                    if (items == null) {
                        items = list.__jrtArray();
                        size = list.__jrtSize();
                        expected = list.__jrtModCount();
                    }
                    if (i == size) {
                        if (unchecked) {
                            check(expected);
                        }
                        return false;
                    }
                    boolean more = r.take((T) items[i++]);
                    if (state.draining) {
                        unchecked = true;
                    } else {
                        check(expected);
                    }
                    return more;
                }
            };
        }
    }

    /**
     * A source that is a collection. The collection says what the stream reports and whether its
     * size is known.
     */
    abstract static class OfElements<T> extends Source<T> {
        final Collection<T> collection;

        OfElements(Collection<T> collection) {
            this.collection = collection;
        }

        @Override
        final int ownCharacteristics() {
            return collection.__jrtCharacteristics() & ~Spliterator.SIZED;
        }

        @Override
        @SuppressWarnings("unchecked")
        final Comparator<? super T> comparator() {
            return (Comparator<? super T>) collection.__jrtComparator();
        }

        @Override
        final long knownSize() {
            return (collection.__jrtCharacteristics() & Spliterator.SIZED) != 0 ? collection.size() : -1;
        }

        /** A concurrent collection guesses its size without being SIZED. */
        @Override
        final long estimate() {
            int guesses = Spliterator.SIZED | Spliterator.CONCURRENT;
            return (collection.__jrtCharacteristics() & guesses) != 0 ? collection.size() : Long.MAX_VALUE;
        }
    }

    /** Any other collection, through its iterator, bound when the terminal operation starts. */
    static final class OfCollection<T> extends OfElements<T> {
        OfCollection(Collection<T> collection) {
            super(collection);
        }

        @Override
        void push(Receiver<? super T> r) {
            Iterator<T> it = collection.iterator();
            while (it.hasNext() && r.take(it.next())) {
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private Iterator<T> it;

                @Override
                boolean advance() {
                    if (it == null) {
                        it = collection.iterator();
                    }
                    return it.hasNext() && r.take(it.next());
                }
            };
        }
    }

    /**
     * A collection with its own whole traversal, used when the pipeline cannot stop early: it visits
     * what the JVM's spliterator visits and throws ConcurrentModificationException at the end. A
     * pipeline that can stop early reads the iterator, which throws at the next element.
     */
    static final class OfTraversal<T> extends OfElements<T> {
        private final Consumer<Consumer<T>> traversal;

        OfTraversal(Collection<T> collection, Consumer<Consumer<T>> traversal) {
            super(collection);
            this.traversal = traversal;
        }

        @Override
        void push(Receiver<? super T> r) {
            if (state.shortCircuit) {
                Iterator<T> it = collection.iterator();
                while (it.hasNext() && r.take(it.next())) {
                }
            } else {
                traverse(r);
            }
            r.done();
        }

        private void traverse(Receiver<? super T> r) {
            traversal.accept(element -> {
                if (!r.take(element)) {
                    throw new IllegalStateException("a pipeline that cannot stop early refused an element");
                }
            });
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private Iterator<T> it;
                private boolean walked;

                @Override
                boolean advance() {
                    if (walked) {
                        return false;
                    }
                    if (it == null) {
                        if (state.draining) {
                            walked = true;
                            traverse(r);
                            return false;
                        }
                        it = collection.iterator();
                    }
                    return it.hasNext() && r.take(it.next());
                }
            };
        }
    }

    /** The elements of an iterator taken from the supplier when the terminal operation starts. */
    static final class OfIterator<T> extends Source<T> {
        private final Supplier<? extends Iterator<? extends T>> supplier;
        private final int characteristics;

        OfIterator(Supplier<? extends Iterator<? extends T>> supplier, int characteristics) {
            this.supplier = supplier;
            this.characteristics = characteristics;
        }

        @Override
        int ownCharacteristics() {
            return characteristics;
        }

        @Override
        void push(Receiver<? super T> r) {
            Iterator<? extends T> it = supplier.get();
            while (it.hasNext() && r.take(it.next())) {
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private Iterator<? extends T> it;

                @Override
                boolean advance() {
                    if (it == null) {
                        it = supplier.get();
                    }
                    return it.hasNext() && r.take(it.next());
                }
            };
        }
    }

    /**
     * Stream.iterate. Without hasNext, next runs only when another element is wanted. With
     * hasNext, each element is tested, passed on, and only then advanced.
     */
    static final class Iterate<T> extends Source<T> {
        private final T seed;
        private final Predicate<? super T> hasNext;
        private final UnaryOperator<T> next;

        /** A null hasNext means the sequence never ends. */
        Iterate(T seed, Predicate<? super T> hasNext, UnaryOperator<T> next) {
            this.seed = seed;
            this.hasNext = hasNext;
            this.next = next;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.ORDERED | Spliterator.IMMUTABLE;
        }

        @Override
        void push(Receiver<? super T> r) {
            T t = seed;
            if (hasNext == null) {
                while (r.take(t)) {
                    t = next.apply(t);
                }
            } else {
                while (hasNext.test(t) && r.take(t)) {
                    t = next.apply(t);
                }
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                private boolean started;
                private T t;

                @Override
                boolean advance() {
                    if (started) {
                        t = next.apply(t);
                    } else {
                        started = true;
                        t = seed;
                    }
                    return (hasNext == null || hasNext.test(t)) && r.take(t);
                }
            };
        }
    }

    static final class Generate<T> extends Source<T> {
        private final Supplier<? extends T> supplier;

        Generate(Supplier<? extends T> supplier) {
            this.supplier = supplier;
        }

        @Override
        int ownCharacteristics() {
            return Spliterator.IMMUTABLE;
        }

        @Override
        void push(Receiver<? super T> r) {
            while (r.take(supplier.get())) {
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new Step(r::done) {
                @Override
                boolean advance() {
                    return r.take(supplier.get());
                }
            };
        }
    }

    static final class Builder<T> implements Stream.Builder<T> {
        private Object[] items = new Object[8];
        private int n;
        private boolean built;

        @Override
        public void accept(T t) {
            if (built) {
                throw new IllegalStateException();
            }
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2);
            }
            items[n++] = t;
        }

        @Override
        public Stream<T> build() {
            if (built) {
                throw new IllegalStateException();
            }
            built = true;
            return new OfArray<>(items, 0, n, n < 2 ? Pipe.VALUES : Spliterator.ORDERED | Spliterator.SUBSIZED);
        }
    }

    /**
     * Stream.concat. It uses both inputs at once. Closing it closes the first input, then the
     * second, then runs its own handlers.
     */
    static <T> Stream<T> concat(Stream<? extends T> a, Stream<? extends T> b) {
        if (a instanceof ObjPipe<? extends T> pipe) {
            pipe.link();
        }
        if (b instanceof ObjPipe<? extends T> pipe) {
            pipe.link();
        }
        Concat<T> c = new Concat<>(a, b);
        // Read once, here: a later change to an input does not show (probe ConcatParallelMode).
        c.state.parallel = a.isParallel() || b.isParallel();
        c.state.addHandler(a::close);
        c.state.addHandler(b::close);
        return c;
    }

    private static final class Concat<T> extends Source<T> {
        private final Stream<? extends T> a;
        private final Stream<? extends T> b;

        Concat(Stream<? extends T> a, Stream<? extends T> b) {
            this.a = a;
            this.b = b;
        }

        @Override
        long knownSize() {
            if (a instanceof ObjPipe<? extends T> pa && b instanceof ObjPipe<? extends T> pb) {
                long sa = pa.knownSize();
                long sb = pb.knownSize();
                return sa < 0 || sb < 0 ? -1 : sa + sb;
            }
            return -1;
        }

        /** What both inputs report, less DISTINCT and SORTED. */
        @Override
        int ownCharacteristics() {
            return of(a) & of(b)
                    & (Spliterator.ORDERED | Spliterator.SUBSIZED | Spliterator.NONNULL | Spliterator.IMMUTABLE);
        }

        private static <T> int of(Stream<? extends T> s) {
            return s instanceof ObjPipe<? extends T> pipe ? pipe.characteristics() : Spliterator.ORDERED;
        }

        @Override
        long estimate() {
            if (a instanceof ObjPipe<? extends T> pa && b instanceof ObjPipe<? extends T> pb) {
                long sum = pa.estimate() + pb.estimate();
                return sum < 0 ? Long.MAX_VALUE : sum;
            }
            return Long.MAX_VALUE;
        }

        /** Tells the gathering stages of both halves what reads them. */
        private void readHalves(ObjStages.Forward<T> forward) {
            if (a instanceof ObjPipe<? extends T> half) {
                half.readByConcat(forward);
            }
            if (b instanceof ObjPipe<? extends T> half) {
                half.readByConcat(forward);
            }
        }

        @Override
        void push(Receiver<? super T> r) {
            ObjStages.Forward<T> forward = new ObjStages.Forward<>(r, state);
            readHalves(forward);
            if (feed(a, forward)) {
                feed(b, forward);
            }
            r.done();
        }

        private static <T> boolean feed(Stream<? extends T> s, ObjStages.Forward<T> forward) {
            if (s instanceof ObjPipe<? extends T> pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                pipe.push(forward);
            } else {
                Iterator<? extends T> it = s.iterator();
                while (it.hasNext() && forward.take(it.next())) {
                }
            }
            return !forward.stopped;
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            ObjStages.Forward<T> forward = new ObjStages.Forward<>(r, state);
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

        private static <T> Cursor start(Stream<? extends T> s, ObjStages.Forward<T> forward) {
            if (s instanceof ObjPipe<? extends T> pipe) {
                pipe.requireSourceOpen();
                pipe.readBy(forward.reader);
                return pipe.cursor(forward);
            }
            Iterator<? extends T> it = s.iterator();
            return () -> it.hasNext() && forward.take(it.next());
        }
    }

    /**
     * The elements of a spliterator, or of the one a supplier gives when the terminal operation
     * starts. A pipeline that cannot stop early takes them with forEachRemaining, and one that can
     * with tryAdvance, as on the JVM.
     */
    static final class OfSpliterator<T> extends Source<T> {
        private final Supplier<? extends Spliterator<T>> supplier;
        private final int declared;
        private Spliterator<T> spliterator;

        /** Either spliterator or supplier is null; characteristics decide whether SIZED counts. */
        OfSpliterator(Spliterator<T> spliterator, Supplier<? extends Spliterator<T>> supplier,
                int characteristics, boolean parallel) {
            this.spliterator = spliterator;
            this.supplier = supplier;
            this.declared = characteristics;
            state.parallel = parallel;
        }

        private Spliterator<T> bind() {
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
        Comparator<? super T> comparator() {
            return bind().getComparator();
        }

        @Override
        long estimate() {
            return bind().estimateSize();
        }

        @Override
        void forEachNull() {
            bind().forEachRemaining((Consumer<? super T>) null);
        }

        /** With no operation on it, the stream hands back the spliterator it was given. */
        @Override
        public Spliterator<T> spliterator() {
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
        void push(Receiver<? super T> r) {
            Spliterator<T> s = bind();
            if (state.shortCircuit) {
                Taker<T> taker = new Taker<>(r);
                while (s.tryAdvance(taker) && taker.more) {
                }
            } else {
                s.forEachRemaining((Consumer<T>) item -> {
                    if (!r.take(item)) {
                        throw new IllegalStateException("a pipeline that cannot stop early refused an element");
                    }
                });
            }
            r.done();
        }

        @Override
        Cursor cursor(Receiver<? super T> r) {
            return new ObjSources.Step(r::done) {
                private Taker<T> taker;

                @Override
                boolean advance() {
                    if (taker == null) {
                        taker = new Taker<>(r);
                    }
                    return bind().tryAdvance(taker) && taker.more;
                }
            };
        }
    }

    /** Passes one value to a receiver and keeps whether the receiver wants more. */
    private static final class Taker<T> implements Consumer<T> {
        private final Receiver<? super T> r;
        boolean more = true;

        Taker(Receiver<? super T> r) {
            this.r = r;
        }

        @Override
        public void accept(T item) {
            more = r.take(item);
        }
    }

}
