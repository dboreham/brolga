package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.IntSummaryStatistics;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.IntToDoubleFunction;
import java.util.function.IntToLongFunction;
import java.util.function.BiConsumer;
import java.util.function.IntBinaryOperator;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import java.util.function.ObjIntConsumer;
import java.util.function.Supplier;

/** One stage of an int stream. It works as ObjPipe does, with int receivers. */
abstract class IntPipe extends Pipe implements IntStream {
    /** A source. */
    IntPipe() {
    }

    /** A stage that reads upstream. */
    IntPipe(Pipe upstream) {
        super(upstream);
    }

    /** Feeds every value to r until a take returns false, then calls r.done() once. */
    abstract void push(IntReceiver r);

    /** Like push for a downstream that takes no value; see ObjPipe.pushNone. */
    abstract void pushNone(IntReceiver r);

    /** A cursor that feeds r one source value per step. The source binds at the first step. */
    abstract Cursor cursor(IntReceiver r);

    // Intermediate operations

    @Override
    public IntStream filter(IntPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new IntStages.Filter(this, predicate);
    }

    @Override
    public IntStream map(IntUnaryOperator mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.Map(this, mapper);
    }

    @Override
    public <U> Stream<U> mapToObj(IntFunction<? extends U> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.MapFromInt<>(this, mapper, MAPPED);
    }

    @Override
    public Stream<Integer> boxed() {
        link();
        return new ObjStages.MapFromInt<>(this, Integer::valueOf, PASSED_ON);
    }

    @Override
    public LongStream mapToLong(IntToLongFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.MapFromInt(this, mapper, MAPPED);
    }

    @Override
    public DoubleStream mapToDouble(IntToDoubleFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.MapFromInt(this, mapper, MAPPED);
    }

    @Override
    public LongStream asLongStream() {
        link();
        return new LongStages.MapFromInt(this, x -> x, PASSED_ON);
    }

    @Override
    public DoubleStream asDoubleStream() {
        link();
        return new DoubleStages.MapFromInt(this, x -> x, PASSED_ON);
    }

    @Override
    public IntStream flatMap(IntFunction<? extends IntStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.FlatMap(this, mapper);
    }

    @Override
    public IntStream mapMulti(IntMapMultiConsumer mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.MapMulti(this, mapper);
    }

    /** Passes each value the first time it is seen, so it is not a barrier. */
    @Override
    public IntStream distinct() {
        link();
        return new IntStages.Distinct(this);
    }

    @Override
    public IntStream sorted() {
        link();
        return new IntStages.Sorted(this);
    }

    @Override
    public IntStream peek(IntConsumer action) {
        Objects.requireNonNull(action);
        link();
        return new IntStages.Peek(this, action);
    }

    @Override
    public IntStream limit(long maxSize) {
        linkLimit(maxSize);
        return new IntStages.Limit(this, maxSize);
    }

    @Override
    public IntStream skip(long n) {
        linkSkip(n);
        return new IntStages.Skip(this, n);
    }

    @Override
    public IntStream takeWhile(IntPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        state.shortCircuit = true;
        return new IntStages.TakeWhile(this, predicate);
    }

    @Override
    public IntStream dropWhile(IntPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new IntStages.DropWhile(this, predicate);
    }

    // BaseStream

    /** Sets the flag isParallel() reports. Pipelines always run sequentially, which the API allows. */
    @Override
    public IntStream parallel() {
        state.parallel = true;
        return this;
    }

    @Override
    public IntStream sequential() {
        state.parallel = false;
        return this;
    }

    @Override
    public IntStream unordered() {
        unorder();
        return this;
    }

    @Override
    public IntStream onClose(Runnable closeHandler) {
        addCloseHandler(closeHandler);
        return this;
    }

    @Override
    public PrimitiveIterator.OfInt iterator() {
        linkTerminal();
        Queue queue = new Queue();
        Cursor cursor = cursor(queue);
        return new PrimitiveIterator.OfInt() {
            private boolean exhausted;
            private boolean used;

            @Override
            public boolean hasNext() {
                used = true;
                while (queue.isEmpty() && !exhausted) {
                    exhausted = !cursor.step();
                }
                return !queue.isEmpty();
            }

            @Override
            public int nextInt() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return queue.poll();
            }

            @Override
            public void forEachRemaining(IntConsumer action) {
                // The two cases are described at ObjPipe's iterator.
                Objects.requireNonNull(action);
                if (used) {
                    while (hasNext()) {
                        action.accept(nextInt());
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

            @Override
            public void forEachRemaining(Consumer<? super Integer> action) {
                Objects.requireNonNull(action);
                forEachRemaining((IntConsumer) action::accept);
            }
        };
    }

    @Override
    public Spliterator.OfInt spliterator() {
        PrimitiveIterator.OfInt it = iterator();
        Report report = new Report();
        return new Spliterator.OfInt() {
            @Override
            public boolean tryAdvance(IntConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                if (!it.hasNext()) {
                    return false;
                }
                report.taken();
                action.accept(it.nextInt());
                return true;
            }

            @Override
            public void forEachRemaining(IntConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                it.forEachRemaining((IntConsumer) item -> {
                    report.taken();
                    action.accept(item);
                });
            }

            @Override
            public void forEachRemaining(Consumer<? super Integer> action) {
                Objects.requireNonNull(action);
                forEachRemaining((IntConsumer) action::accept);
            }

            @Override
            public Spliterator.OfInt trySplit() {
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
            public Comparator<? super Integer> getComparator() {
                return (Comparator<? super Integer>) report.comparator();
            }
        };
    }

    // Terminal operations

    @Override
    public void forEach(IntConsumer action) {
        link();
        if (action == null) {
            forEachNull();
            return;
        }
        requireSourceOpen();
        push(new IntReceiver() {
            @Override
            public boolean take(int item) {
                action.accept(item);
                return true;
            }

            @Override
            public void done() {
            }
        });
    }

    /**
     * forEach(null) on this stage, which the JVM refuses at once. A source made from a spliterator
     * hands the null on instead, so the spliterator decides (fixture StreamState).
     */
    void forEachNull() {
        throw new NullPointerException();
    }

    @Override
    public void forEachOrdered(IntConsumer action) {
        forEach(action);
    }

    @Override
    public int[] toArray() {
        linkTerminal();
        long size = knownSize();
        Gather g = new Gather(size >= 0 && size < Integer.MAX_VALUE - 8 ? (int) size : 10);
        push(g);
        return g.n == g.items.length ? g.items : Arrays.copyOf(g.items, g.n);
    }

    @Override
    public int reduce(int identity, IntBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Fold f = new Fold(identity, op);
        push(f);
        return f.result;
    }

    @Override
    public OptionalInt reduce(IntBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Reduce r = new Reduce(op);
        push(r);
        return r.seen ? OptionalInt.of(r.result) : OptionalInt.empty();
    }

    @Override
    public <R> R collect(Supplier<R> supplier, ObjIntConsumer<R> accumulator, BiConsumer<R, R> combiner) {
        Objects.requireNonNull(supplier);
        Objects.requireNonNull(accumulator);
        Objects.requireNonNull(combiner);
        linkTerminal();
        R container = supplier.get();
        push(new IntReceiver() {
            @Override
            public boolean take(int item) {
                accumulator.accept(container, item);
                return true;
            }

            @Override
            public void done() {
            }
        });
        return container;
    }

    @Override
    public int sum() {
        linkTerminal();
        Sum s = new Sum();
        push(s);
        return s.sum;
    }

    @Override
    public OptionalInt min() {
        return reduce(Math::min);
    }

    @Override
    public OptionalInt max() {
        return reduce(Math::max);
    }

    /** Does not traverse when the size is known, so peek and map do not run, as on the JVM. */
    @Override
    public long count() {
        linkTerminal();
        long size = knownSize();
        if (size >= 0) {
            return size;
        }
        Count c = new Count();
        push(c);
        return c.n;
    }

    @Override
    public OptionalDouble average() {
        IntSummaryStatistics stats = summaryStatistics();
        return stats.getCount() == 0 ? OptionalDouble.empty() : OptionalDouble.of(stats.getAverage());
    }

    @Override
    public IntSummaryStatistics summaryStatistics() {
        linkTerminal();
        IntSummaryStatistics stats = new IntSummaryStatistics();
        push(new IntReceiver() {
            @Override
            public boolean take(int item) {
                stats.accept(item);
                return true;
            }

            @Override
            public void done() {
            }
        });
        return stats;
    }

    /**
     * Whether the predicate gives {@code outcome} for some element, which all three matches can be
     * put as. A null predicate is refused before the stage is looked at or used, and the source
     * runs as for any pipeline that stops early (probe StreamMatch).
     */
    private boolean exists(IntPredicate predicate, boolean outcome) {
        Objects.requireNonNull(predicate);
        linkTerminal();
        state.shortCircuit = true;
        Search search = new Search(predicate, outcome);
        push(search);
        return search.found;
    }

    @Override
    public boolean anyMatch(IntPredicate predicate) {
        return exists(predicate, true);
    }

    @Override
    public boolean allMatch(IntPredicate predicate) {
        return !exists(predicate, false);
    }

    @Override
    public boolean noneMatch(IntPredicate predicate) {
        return !exists(predicate, true);
    }

    @Override
    public OptionalInt findFirst() {
        linkTerminal();
        state.shortCircuit = true;
        First f = new First();
        push(f);
        return f.found ? OptionalInt.of(f.item) : OptionalInt.empty();
    }

    @Override
    public OptionalInt findAny() {
        return findFirst();
    }

    // Terminal receivers

    private static final class Gather implements IntReceiver {
        int[] items;
        int n;

        Gather(int capacity) {
            items = new int[capacity];
        }

        @Override
        public boolean take(int item) {
            if (n == items.length) {
                items = Arrays.copyOf(items, n * 2 + 10);
            }
            items[n++] = item;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Fold implements IntReceiver {
        private final IntBinaryOperator op;
        int result;

        Fold(int identity, IntBinaryOperator op) {
            this.result = identity;
            this.op = op;
        }

        @Override
        public boolean take(int item) {
            result = op.applyAsInt(result, item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Reduce implements IntReceiver {
        private final IntBinaryOperator op;
        boolean seen;
        int result;

        Reduce(IntBinaryOperator op) {
            this.op = op;
        }

        @Override
        public boolean take(int item) {
            if (seen) {
                result = op.applyAsInt(result, item);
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

    private static final class Sum implements IntReceiver {
        int sum;

        @Override
        public boolean take(int item) {
            sum += item;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Count implements IntReceiver {
        long n;

        @Override
        public boolean take(int item) {
            n++;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Search implements IntReceiver {
        private final IntPredicate predicate;
        private final boolean outcome;
        boolean found;

        Search(IntPredicate predicate, boolean outcome) {
            this.predicate = predicate;
            this.outcome = outcome;
        }

        @Override
        public boolean take(int item) {
            found = predicate.test(item) == outcome;
            return !found;
        }

        /** A mapMulti mapper can emit after the answer is known; the predicate is then left alone. */
        @Override
        public boolean offer(int item) {
            return !found && take(item);
        }

        @Override
        public void done() {
        }
    }

    private static final class First implements IntReceiver {
        boolean found;
        int item;

        @Override
        public boolean take(int item) {
            found = true;
            this.item = item;
            return false;
        }

        @Override
        public boolean offer(int item) {
            if (!found) {
                take(item);
            }
            return false;
        }

        @Override
        public void done() {
        }
    }

    /** Holds the values one cursor step produced, for the iterator to hand out. */
    private static final class Queue implements IntReceiver {
        /** Where the values go instead of being held, during a forEachRemaining. */
        IntConsumer direct;

        private int[] items = new int[0];
        private int head;
        private int size;

        @Override
        public boolean take(int item) {
            if (direct != null) {
                direct.accept(item);
                return true;
            }
            if (size == items.length) {
                int[] grown = new int[Math.max(4, items.length * 2)];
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

        int poll() {
            int item = items[head];
            head = (head + 1) % items.length;
            size--;
            return item;
        }
    }
}
