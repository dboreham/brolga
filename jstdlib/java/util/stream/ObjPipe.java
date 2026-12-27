package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Spliterator;
import java.util.TemplateCollections;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.IntConsumer;
import java.util.function.LongConsumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/**
 * One stage of an object stream. Building a pipeline only links stages. The terminal operation
 * builds one Receiver per stage, from the last stage back to the source, and the source pushes
 * each element through all of them before reading the next.
 */
abstract class ObjPipe<T> extends Pipe implements Stream<T> {
    /** A source. */
    ObjPipe() {
    }

    /** A stage that reads upstream. */
    ObjPipe(Pipe upstream) {
        super(upstream);
    }

    /** Feeds every element to r until a take returns false, then calls r.done() once. */
    abstract void push(Receiver<? super T> r);

    /**
     * Like push for a downstream that takes no element, as after limit(0): sources read nothing,
     * but a barrier such as sorted still reads its whole upstream, as on the JVM.
     */
    abstract void pushNone(Receiver<? super T> r);

    /** A cursor that feeds r one source element per step. The source binds at the first step. */
    abstract Cursor cursor(Receiver<? super T> r);

    // Intermediate operations

    @Override
    public Stream<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new ObjStages.Filter<>(this, predicate);
    }

    @Override
    public <R> Stream<R> map(Function<? super T, ? extends R> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.Map<>(this, mapper);
    }

    @Override
    public IntStream mapToInt(ToIntFunction<? super T> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.MapFromObj<>(this, mapper);
    }

    @Override
    public LongStream mapToLong(ToLongFunction<? super T> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.MapFromObj<>(this, mapper);
    }

    @Override
    public DoubleStream mapToDouble(ToDoubleFunction<? super T> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.MapFromObj<>(this, mapper);
    }

    @Override
    public <R> Stream<R> flatMap(Function<? super T, ? extends Stream<? extends R>> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.FlatMap<>(this, mapper);
    }

    @Override
    public IntStream flatMapToInt(Function<? super T, ? extends IntStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.FlatMapFromObj<>(this, mapper);
    }

    @Override
    public LongStream flatMapToLong(Function<? super T, ? extends LongStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.FlatMapFromObj<>(this, mapper);
    }

    @Override
    public DoubleStream flatMapToDouble(Function<? super T, ? extends DoubleStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.FlatMapFromObj<>(this, mapper);
    }

    @Override
    public <R> Stream<R> mapMulti(BiConsumer<? super T, ? super Consumer<R>> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.MapMulti<>(this, mapper);
    }

    @Override
    public IntStream mapMultiToInt(BiConsumer<? super T, ? super IntConsumer> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.MapMultiFromObj<>(this, mapper);
    }

    @Override
    public LongStream mapMultiToLong(BiConsumer<? super T, ? super LongConsumer> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.MapMultiFromObj<>(this, mapper);
    }

    @Override
    public DoubleStream mapMultiToDouble(BiConsumer<? super T, ? super DoubleConsumer> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.MapMultiFromObj<>(this, mapper);
    }

    @Override
    public Stream<T> distinct() {
        link();
        return new ObjStages.Distinct<>(this);
    }

    @Override
    public Stream<T> sorted() {
        link();
        return new ObjStages.Sorted<>(this, null);
    }

    @Override
    public Stream<T> sorted(Comparator<? super T> comparator) {
        link();
        Objects.requireNonNull(comparator);
        return new ObjStages.Sorted<>(this, comparator);
    }

    @Override
    public Stream<T> peek(Consumer<? super T> action) {
        Objects.requireNonNull(action);
        link();
        return new ObjStages.Peek<>(this, action);
    }

    @Override
    public Stream<T> limit(long maxSize) {
        linkLimit(maxSize);
        return new ObjStages.Limit<>(this, maxSize);
    }

    @Override
    public Stream<T> skip(long n) {
        linkSkip(n);
        return new ObjStages.Skip<>(this, n);
    }

    @Override
    public Stream<T> takeWhile(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        link();
        state.shortCircuit = true;
        return new ObjStages.TakeWhile<>(this, predicate);
    }

    @Override
    public Stream<T> dropWhile(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new ObjStages.DropWhile<>(this, predicate);
    }

    @Override
    public <R> Stream<R> gather(Gatherer<? super T, ?, R> gatherer) {
        linkGather(gatherer);
        return new Gathering<>(this, gatherer);
    }

    /**
     * Marks this stage used by gather. The JVM asks for the integrator first, so a null gatherer
     * leaves the stream usable. Only a greedy integrator never ends the source early.
     */
    final void linkGather(Gatherer<?, ?, ?> gatherer) {
        boolean greedy = gatherer.integrator() instanceof Gatherer.Integrator.Greedy;
        link();
        if (!greedy) {
            state.shortCircuit = true;
        }
    }

    // BaseStream

    /** Sets the flag isParallel() reports. Pipelines always run sequentially, which the API allows. */
    @Override
    public Stream<T> parallel() {
        state.parallel = true;
        return this;
    }

    @Override
    public Stream<T> sequential() {
        state.parallel = false;
        return this;
    }

    @Override
    public Stream<T> unordered() {
        unorder();
        return this;
    }

    @Override
    public Stream<T> onClose(Runnable closeHandler) {
        addCloseHandler(closeHandler);
        return this;
    }

    @Override
    public Iterator<T> iterator() {
        linkTerminal();
        return new PipeIterator<>(this);
    }

    @Override
    public Spliterator<T> spliterator() {
        Iterator<T> it = iterator();
        Report report = new Report();
        return new Spliterator<>() {
            @Override
            public boolean tryAdvance(Consumer<? super T> action) {
                Objects.requireNonNull(action);
                report.start();
                if (!it.hasNext()) {
                    return false;
                }
                report.taken();
                action.accept(it.next());
                return true;
            }

            @Override
            public void forEachRemaining(Consumer<? super T> action) {
                Objects.requireNonNull(action);
                report.start();
                it.forEachRemaining(item -> {
                    report.taken();
                    action.accept(item);
                });
            }

            @Override
            public Spliterator<T> trySplit() {
                return null;
            }

            @Override
            public long estimateSize() {
                return report.estimate();
            }

            @Override
            public int characteristics() {
                return report.characteristics();
            }

            @Override
            @SuppressWarnings("unchecked")
            public Comparator<? super T> getComparator() {
                return (Comparator<? super T>) report.comparator();
            }
        };
    }

    // Terminal operations

    @Override
    public void forEach(Consumer<? super T> action) {
        link();
        if (action == null) {
            forEachNull();
            return;
        }
        requireSourceOpen();
        push(new Each<>(action));
    }

    /**
     * forEach(null) on this stage, which the JVM refuses at once. A source made from a spliterator
     * hands the null on instead, so the spliterator decides (fixture StreamState).
     */
    void forEachNull() {
        throw new NullPointerException();
    }

    @Override
    public void forEachOrdered(Consumer<? super T> action) {
        forEach(action);
    }

    @Override
    public Object[] toArray() {
        linkTerminal();
        return gather();
    }

    @Override
    @SuppressWarnings({"SuspiciousSystemArraycopy", "unchecked"})
    public <A> A[] toArray(IntFunction<A[]> generator) {
        linkTerminal();
        // The JVM calls the generator before it reads a source of known size, and after reading any
        // other, so only then does a missing generator wait for the source (fixture StreamState).
        boolean sized = knownSize() >= 0;
        if (sized) {
            Objects.requireNonNull(generator);
        }
        Object[] items = gather();
        A[] out = generator.apply(items.length);
        // By probe (fixture StreamToArray), a longer array is refused only by a sequential stream of
        // known size; otherwise its other slots are left as they were.
        if (out.length != items.length) {
            if (sized && (out.length < items.length || !isParallel())) {
                throw new IllegalStateException(
                        "Begin size " + items.length + " is not equal to fixed size " + out.length);
            }
            if (out.length < items.length) {
                throw new IndexOutOfBoundsException("does not fit");
            }
        }
        if (sized) {
            // One store at a time, so a refused element is named as on the JVM.
            for (int i = 0; i < items.length; i++) {
                out[i] = (A) items[i];
            }
        } else {
            System.arraycopy(items, 0, out, 0, items.length);
        }
        return out;
    }

    @Override
    public List<T> toList() {
        linkTerminal();
        return new TemplateCollections.ListAllowingNulls<>(gather());
    }

    /** Every element, in an array of exactly that length. */
    private Object[] gather() {
        Gather<T> g = new Gather<>(knownSize());
        push(g);
        return g.result();
    }

    @Override
    public T reduce(T identity, BinaryOperator<T> accumulator) {
        Objects.requireNonNull(accumulator);
        linkTerminal();
        Fold<T, T> f = new Fold<>(identity, accumulator);
        push(f);
        return f.result;
    }

    @Override
    public Optional<T> reduce(BinaryOperator<T> accumulator) {
        Objects.requireNonNull(accumulator);
        linkTerminal();
        Reduce<T> r = new Reduce<>(accumulator);
        push(r);
        return r.seen ? Optional.of(r.result) : Optional.empty();
    }

    @Override
    public <U> U reduce(U identity, BiFunction<U, ? super T, U> accumulator, BinaryOperator<U> combiner) {
        Objects.requireNonNull(accumulator);
        Objects.requireNonNull(combiner);
        linkTerminal();
        Fold<T, U> f = new Fold<>(identity, accumulator);
        push(f);
        return f.result;
    }

    @Override
    public <R> R collect(Supplier<R> supplier, BiConsumer<R, ? super T> accumulator, BiConsumer<R, R> combiner) {
        Objects.requireNonNull(supplier);
        Objects.requireNonNull(accumulator);
        Objects.requireNonNull(combiner);
        linkTerminal();
        Collect<T, R> c = new Collect<>(supplier.get(), accumulator);
        push(c);
        return c.container;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <R, A> R collect(Collector<? super T, A, R> collector) {
        Objects.requireNonNull(collector);
        linkTerminal();
        Collect<T, A> c = new Collect<>(collector.supplier().get(), collector.accumulator());
        push(c);
        if (collector.characteristics().contains(Collector.Characteristics.IDENTITY_FINISH)) {
            return (R) c.container;
        }
        return collector.finisher().apply(c.container);
    }

    @Override
    public Optional<T> min(Comparator<? super T> comparator) {
        Objects.requireNonNull(comparator);
        return reduce((a, b) -> comparator.compare(a, b) <= 0 ? a : b);
    }

    @Override
    public Optional<T> max(Comparator<? super T> comparator) {
        Objects.requireNonNull(comparator);
        return reduce((a, b) -> comparator.compare(a, b) >= 0 ? a : b);
    }

    /** Does not traverse when the size is known, so peek and map do not run, as on the JVM. */
    @Override
    public long count() {
        linkTerminal();
        long size = knownSize();
        if (size >= 0) {
            return size;
        }
        Count<T> c = new Count<>();
        push(c);
        return c.n;
    }

    /**
     * Whether the predicate gives {@code outcome} for some element, which all three matches can be
     * put as. A null predicate is refused before the stage is looked at or used, and the source
     * runs as for any pipeline that stops early (probe StreamMatch).
     */
    private boolean exists(Predicate<? super T> predicate, boolean outcome) {
        Objects.requireNonNull(predicate);
        linkTerminal();
        state.shortCircuit = true;
        Search<T> search = new Search<>(predicate, outcome);
        push(search);
        return search.found;
    }

    @Override
    public boolean anyMatch(Predicate<? super T> predicate) {
        return exists(predicate, true);
    }

    @Override
    public boolean allMatch(Predicate<? super T> predicate) {
        return !exists(predicate, false);
    }

    @Override
    public boolean noneMatch(Predicate<? super T> predicate) {
        return !exists(predicate, true);
    }

    @Override
    public Optional<T> findFirst() {
        linkTerminal();
        state.shortCircuit = true;
        First<T> f = new First<>();
        push(f);
        return f.found ? Optional.of(f.item) : Optional.empty();
    }

    @Override
    public Optional<T> findAny() {
        return findFirst();
    }

    // Terminal receivers

    private static final class Each<T> implements Receiver<T> {
        private final Consumer<? super T> action;

        Each(Consumer<? super T> action) {
            this.action = action;
        }

        @Override
        public boolean take(T item) {
            action.accept(item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    static final class Gather<T> implements Receiver<T> {
        private Object[] items;
        private int n;

        Gather(long size) {
            items = new Object[size >= 0 && size < Integer.MAX_VALUE - 8 ? (int) size : 10];
        }

        @Override
        public boolean take(T item) {
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2 + 10);
            }
            items[n++] = item;
            return true;
        }

        @Override
        public void done() {
        }

        Object[] result() {
            return n == items.length ? items : Arrays.copyOf(items, n);
        }
    }

    private static final class Fold<T, U> implements Receiver<T> {
        private final BiFunction<U, ? super T, U> accumulator;
        U result;

        Fold(U identity, BiFunction<U, ? super T, U> accumulator) {
            this.result = identity;
            this.accumulator = accumulator;
        }

        @Override
        public boolean take(T item) {
            result = accumulator.apply(result, item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Reduce<T> implements Receiver<T> {
        private final BinaryOperator<T> accumulator;
        boolean seen;
        T result;

        Reduce(BinaryOperator<T> accumulator) {
            this.accumulator = accumulator;
        }

        @Override
        public boolean take(T item) {
            if (seen) {
                result = accumulator.apply(result, item);
            } else {
                seen = true;
                result = item;
            }
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Collect<T, R> implements Receiver<T> {
        private final BiConsumer<R, ? super T> accumulator;
        final R container;

        Collect(R container, BiConsumer<R, ? super T> accumulator) {
            this.container = container;
            this.accumulator = accumulator;
        }

        @Override
        public boolean take(T item) {
            accumulator.accept(container, item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Count<T> implements Receiver<T> {
        long n;

        @Override
        public boolean take(T item) {
            n++;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Search<T> implements Receiver<T> {
        private final Predicate<? super T> predicate;
        private final boolean outcome;
        boolean found;

        Search(Predicate<? super T> predicate, boolean outcome) {
            this.predicate = predicate;
            this.outcome = outcome;
        }

        @Override
        public boolean take(T item) {
            found = predicate.test(item) == outcome;
            return !found;
        }

        /** A mapMulti mapper can emit after the answer is known; the predicate is then left alone. */
        @Override
        public boolean offer(T item) {
            return !found && take(item);
        }

        @Override
        public void done() {
        }
    }

    private static final class First<T> implements Receiver<T> {
        boolean found;
        T item;

        @Override
        public boolean take(T item) {
            found = true;
            this.item = item;
            return false;
        }

        @Override
        public boolean offer(T item) {
            if (!found) {
                take(item);
            }
            return false;
        }

        @Override
        public void done() {
        }
    }

    /** Holds the elements one cursor step produced, for the iterator to hand out. */
    private static final class Queue<T> implements Receiver<T> {
        /** Where the values go instead of being held, during a forEachRemaining. */
        Consumer<? super T> direct;

        private Object[] items = new Object[0];
        private int head;
        private int size;

        @Override
        public boolean take(T item) {
            if (direct != null) {
                direct.accept(item);
                return true;
            }
            if (size == items.length) {
                Object[] grown = new Object[Math.max(4, items.length * 2)];
                for (int i = 0; i < size; i++) {
                    grown[i] = items[(head + i) % items.length];
                }
                items = grown;
                head = 0;
            }
            items[(head + size) % items.length] = item;
            size++;
            return true;
        }

        @Override
        public void done() {
        }

        boolean isEmpty() {
            return size == 0;
        }

        @SuppressWarnings("unchecked")
        T poll() {
            T item = (T) items[head];
            items[head] = null;
            head = (head + 1) % items.length;
            size--;
            return item;
        }
    }

    private static final class PipeIterator<T> implements Iterator<T> {
        private final Cursor cursor;
        private final Queue<T> queue = new Queue<>();
        private boolean exhausted;
        /** hasNext() or a completed forEachRemaining has run; next() goes through hasNext(). */
        private boolean used;
        private final PipeState state;

        PipeIterator(ObjPipe<T> pipe) {
            this.cursor = pipe.cursor(queue);
            this.state = pipe.state;
        }

        @Override
        public boolean hasNext() {
            used = true;
            while (queue.isEmpty() && !exhausted) {
                exhausted = !cursor.step();
            }
            return !queue.isEmpty();
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return queue.poll();
        }

        @Override
        public void forEachRemaining(Consumer<? super T> action) {
            // A used iterator hands out what next() gives. An unused one has each value go to the action
            // as the stages give it, and is empty to the action meanwhile (fixture StreamStageOrder).
            Objects.requireNonNull(action);
            if (used) {
                while (hasNext()) {
                    action.accept(next());
                }
                return;
            }
            used = true;
            exhausted = true;
            queue.direct = action;
            state.draining = !state.shortCircuit;
            boolean completed = false;
            try {
                while (cursor.step()) {
                }
                completed = true;
            } finally {
                queue.direct = null;
                state.draining = false;
                used = completed;
                exhausted = completed;
            }
        }
    }
}
