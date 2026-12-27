package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LongSummaryStatistics;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.LongToDoubleFunction;
import java.util.function.LongToIntFunction;
import java.util.function.BiConsumer;
import java.util.function.LongBinaryOperator;
import java.util.function.LongConsumer;
import java.util.function.LongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongUnaryOperator;
import java.util.function.ObjLongConsumer;
import java.util.function.Supplier;

/** One stage of a long stream. It works as ObjPipe does, with long receivers. */
abstract class LongPipe extends Pipe implements LongStream {
    /** A source. */
    LongPipe() {
    }

    /** A stage that reads upstream. */
    LongPipe(Pipe upstream) {
        super(upstream);
    }

    /** Feeds every value to r until a take returns false, then calls r.done() once. */
    abstract void push(LongReceiver r);

    /** Like push for a downstream that takes no value; see ObjPipe.pushNone. */
    abstract void pushNone(LongReceiver r);

    /** A cursor that feeds r one source value per step. The source binds at the first step. */
    abstract Cursor cursor(LongReceiver r);

    // Intermediate operations

    @Override
    public LongStream filter(LongPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new LongStages.Filter(this, predicate);
    }

    @Override
    public LongStream map(LongUnaryOperator mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.Map(this, mapper);
    }

    @Override
    public <U> Stream<U> mapToObj(LongFunction<? extends U> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.MapFromLong<>(this, mapper, MAPPED);
    }

    @Override
    public Stream<Long> boxed() {
        link();
        return new ObjStages.MapFromLong<>(this, Long::valueOf, PASSED_ON);
    }

    @Override
    public IntStream mapToInt(LongToIntFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.MapFromLong(this, mapper);
    }

    @Override
    public DoubleStream mapToDouble(LongToDoubleFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.MapFromLong(this, mapper, MAPPED);
    }

    @Override
    public DoubleStream asDoubleStream() {
        link();
        // Two longs can widen to one double, so DISTINCT does not carry.
        return new DoubleStages.MapFromLong(this, x -> x, PASSED_ON & ~Spliterator.DISTINCT);
    }

    @Override
    public LongStream flatMap(LongFunction<? extends LongStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.FlatMap(this, mapper);
    }

    @Override
    public LongStream mapMulti(LongMapMultiConsumer mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.MapMulti(this, mapper);
    }

    /** Passes each value the first time it is seen, so it is not a barrier. */
    @Override
    public LongStream distinct() {
        link();
        return new LongStages.Distinct(this);
    }

    @Override
    public LongStream sorted() {
        link();
        return new LongStages.Sorted(this);
    }

    @Override
    public LongStream peek(LongConsumer action) {
        Objects.requireNonNull(action);
        link();
        return new LongStages.Peek(this, action);
    }

    @Override
    public LongStream limit(long maxSize) {
        linkLimit(maxSize);
        return new LongStages.Limit(this, maxSize);
    }

    @Override
    public LongStream skip(long n) {
        linkSkip(n);
        return new LongStages.Skip(this, n);
    }

    @Override
    public LongStream takeWhile(LongPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        state.shortCircuit = true;
        return new LongStages.TakeWhile(this, predicate);
    }

    @Override
    public LongStream dropWhile(LongPredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new LongStages.DropWhile(this, predicate);
    }

    // BaseStream

    /** Sets the flag isParallel() reports. Pipelines always run sequentially, which the API allows. */
    @Override
    public LongStream parallel() {
        state.parallel = true;
        return this;
    }

    @Override
    public LongStream sequential() {
        state.parallel = false;
        return this;
    }

    @Override
    public LongStream unordered() {
        unorder();
        return this;
    }

    @Override
    public LongStream onClose(Runnable closeHandler) {
        addCloseHandler(closeHandler);
        return this;
    }

    @Override
    public PrimitiveIterator.OfLong iterator() {
        linkTerminal();
        Queue queue = new Queue();
        Cursor cursor = cursor(queue);
        return new PrimitiveIterator.OfLong() {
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
            public long nextLong() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return queue.poll();
            }

            @Override
            public void forEachRemaining(LongConsumer action) {
                // The two cases are described at ObjPipe's iterator.
                Objects.requireNonNull(action);
                if (used) {
                    while (hasNext()) {
                        action.accept(nextLong());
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
            public void forEachRemaining(Consumer<? super Long> action) {
                Objects.requireNonNull(action);
                forEachRemaining((LongConsumer) action::accept);
            }
        };
    }

    @Override
    public Spliterator.OfLong spliterator() {
        PrimitiveIterator.OfLong it = iterator();
        Report report = new Report();
        return new Spliterator.OfLong() {
            @Override
            public boolean tryAdvance(LongConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                if (!it.hasNext()) {
                    return false;
                }
                report.taken();
                action.accept(it.nextLong());
                return true;
            }

            @Override
            public void forEachRemaining(LongConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                it.forEachRemaining((LongConsumer) item -> {
                    report.taken();
                    action.accept(item);
                });
            }

            @Override
            public void forEachRemaining(Consumer<? super Long> action) {
                Objects.requireNonNull(action);
                forEachRemaining((LongConsumer) action::accept);
            }

            @Override
            public Spliterator.OfLong trySplit() {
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
            public Comparator<? super Long> getComparator() {
                return (Comparator<? super Long>) report.comparator();
            }
        };
    }

    // Terminal operations

    @Override
    public void forEach(LongConsumer action) {
        link();
        if (action == null) {
            forEachNull();
            return;
        }
        requireSourceOpen();
        push(new LongReceiver() {
            @Override
            public boolean take(long item) {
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
    public void forEachOrdered(LongConsumer action) {
        forEach(action);
    }

    @Override
    public long[] toArray() {
        linkTerminal();
        long size = knownSize();
        Gather g = new Gather(size >= 0 && size < Integer.MAX_VALUE - 8 ? (int) size : 10);
        push(g);
        return g.n == g.items.length ? g.items : Arrays.copyOf(g.items, g.n);
    }

    @Override
    public long reduce(long identity, LongBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Fold f = new Fold(identity, op);
        push(f);
        return f.result;
    }

    @Override
    public OptionalLong reduce(LongBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Reduce r = new Reduce(op);
        push(r);
        return r.seen ? OptionalLong.of(r.result) : OptionalLong.empty();
    }

    @Override
    public <R> R collect(Supplier<R> supplier, ObjLongConsumer<R> accumulator, BiConsumer<R, R> combiner) {
        Objects.requireNonNull(supplier);
        Objects.requireNonNull(accumulator);
        Objects.requireNonNull(combiner);
        linkTerminal();
        R container = supplier.get();
        push(new LongReceiver() {
            @Override
            public boolean take(long item) {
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
    public long sum() {
        linkTerminal();
        Sum s = new Sum();
        push(s);
        return s.sum;
    }

    @Override
    public OptionalLong min() {
        return reduce(Math::min);
    }

    @Override
    public OptionalLong max() {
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
        LongSummaryStatistics stats = summaryStatistics();
        return stats.getCount() == 0 ? OptionalDouble.empty() : OptionalDouble.of(stats.getAverage());
    }

    @Override
    public LongSummaryStatistics summaryStatistics() {
        linkTerminal();
        LongSummaryStatistics stats = new LongSummaryStatistics();
        push(new LongReceiver() {
            @Override
            public boolean take(long item) {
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
    private boolean exists(LongPredicate predicate, boolean outcome) {
        Objects.requireNonNull(predicate);
        linkTerminal();
        state.shortCircuit = true;
        Search search = new Search(predicate, outcome);
        push(search);
        return search.found;
    }

    @Override
    public boolean anyMatch(LongPredicate predicate) {
        return exists(predicate, true);
    }

    @Override
    public boolean allMatch(LongPredicate predicate) {
        return !exists(predicate, false);
    }

    @Override
    public boolean noneMatch(LongPredicate predicate) {
        return !exists(predicate, true);
    }

    @Override
    public OptionalLong findFirst() {
        linkTerminal();
        state.shortCircuit = true;
        First f = new First();
        push(f);
        return f.found ? OptionalLong.of(f.item) : OptionalLong.empty();
    }

    @Override
    public OptionalLong findAny() {
        return findFirst();
    }

    // Terminal receivers

    private static final class Gather implements LongReceiver {
        long[] items;
        int n;

        Gather(int capacity) {
            items = new long[capacity];
        }

        @Override
        public boolean take(long item) {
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

    private static final class Fold implements LongReceiver {
        private final LongBinaryOperator op;
        long result;

        Fold(long identity, LongBinaryOperator op) {
            this.result = identity;
            this.op = op;
        }

        @Override
        public boolean take(long item) {
            result = op.applyAsLong(result, item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Reduce implements LongReceiver {
        private final LongBinaryOperator op;
        boolean seen;
        long result;

        Reduce(LongBinaryOperator op) {
            this.op = op;
        }

        @Override
        public boolean take(long item) {
            if (seen) {
                result = op.applyAsLong(result, item);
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

    private static final class Sum implements LongReceiver {
        long sum;

        @Override
        public boolean take(long item) {
            sum += item;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Count implements LongReceiver {
        long n;

        @Override
        public boolean take(long item) {
            n++;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Search implements LongReceiver {
        private final LongPredicate predicate;
        private final boolean outcome;
        boolean found;

        Search(LongPredicate predicate, boolean outcome) {
            this.predicate = predicate;
            this.outcome = outcome;
        }

        @Override
        public boolean take(long item) {
            found = predicate.test(item) == outcome;
            return !found;
        }

        /** A mapMulti mapper can emit after the answer is known; the predicate is then left alone. */
        @Override
        public boolean offer(long item) {
            return !found && take(item);
        }

        @Override
        public void done() {
        }
    }

    private static final class First implements LongReceiver {
        boolean found;
        long item;

        @Override
        public boolean take(long item) {
            found = true;
            this.item = item;
            return false;
        }

        @Override
        public boolean offer(long item) {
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
    private static final class Queue implements LongReceiver {
        /** Where the values go instead of being held, during a forEachRemaining. */
        LongConsumer direct;

        private long[] items = new long[0];
        private int head;
        private int size;

        @Override
        public boolean take(long item) {
            if (direct != null) {
                direct.accept(item);
                return true;
            }
            if (size == items.length) {
                long[] grown = new long[Math.max(4, items.length * 2)];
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

        long poll() {
            long item = items[head];
            head = (head + 1) % items.length;
            size--;
            return item;
        }
    }
}
