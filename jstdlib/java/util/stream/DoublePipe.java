package java.util.stream;

import java.util.Arrays;
import java.util.Comparator;
import java.util.DoubleSummaryStatistics;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.OptionalDouble;
import java.util.PrimitiveIterator;
import java.util.Spliterator;
import java.util.function.Consumer;
import java.util.function.DoubleToLongFunction;
import java.util.function.DoubleToIntFunction;
import java.util.function.BiConsumer;
import java.util.function.DoubleBinaryOperator;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoublePredicate;
import java.util.function.DoubleUnaryOperator;
import java.util.function.ObjDoubleConsumer;
import java.util.function.Supplier;

/** One stage of a double stream. It works as ObjPipe does, with double receivers. */
abstract class DoublePipe extends Pipe implements DoubleStream {
    /** A source. */
    DoublePipe() {
    }

    /** A stage that reads upstream. */
    DoublePipe(Pipe upstream) {
        super(upstream);
    }

    /** Feeds every value to r until a take returns false, then calls r.done() once. */
    abstract void push(DoubleReceiver r);

    /** Like push for a downstream that takes no value; see ObjPipe.pushNone. */
    abstract void pushNone(DoubleReceiver r);

    /** A cursor that feeds r one source value per step. The source binds at the first step. */
    abstract Cursor cursor(DoubleReceiver r);

    // Intermediate operations

    @Override
    public DoubleStream filter(DoublePredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new DoubleStages.Filter(this, predicate);
    }

    @Override
    public DoubleStream map(DoubleUnaryOperator mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.Map(this, mapper);
    }

    @Override
    public <U> Stream<U> mapToObj(DoubleFunction<? extends U> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new ObjStages.MapFromDouble<>(this, mapper, MAPPED);
    }

    @Override
    public Stream<Double> boxed() {
        link();
        return new ObjStages.MapFromDouble<>(this, Double::valueOf, PASSED_ON);
    }

    @Override
    public IntStream mapToInt(DoubleToIntFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new IntStages.MapFromDouble(this, mapper);
    }

    @Override
    public LongStream mapToLong(DoubleToLongFunction mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new LongStages.MapFromDouble(this, mapper);
    }

    @Override
    public DoubleStream flatMap(DoubleFunction<? extends DoubleStream> mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.FlatMap(this, mapper);
    }

    @Override
    public DoubleStream mapMulti(DoubleMapMultiConsumer mapper) {
        Objects.requireNonNull(mapper);
        link();
        return new DoubleStages.MapMulti(this, mapper);
    }

    /** Passes each value the first time it is seen, so it is not a barrier. */
    @Override
    public DoubleStream distinct() {
        link();
        return new DoubleStages.Distinct(this);
    }

    @Override
    public DoubleStream sorted() {
        link();
        return new DoubleStages.Sorted(this);
    }

    @Override
    public DoubleStream peek(DoubleConsumer action) {
        Objects.requireNonNull(action);
        link();
        return new DoubleStages.Peek(this, action);
    }

    @Override
    public DoubleStream limit(long maxSize) {
        linkLimit(maxSize);
        return new DoubleStages.Limit(this, maxSize);
    }

    @Override
    public DoubleStream skip(long n) {
        linkSkip(n);
        return new DoubleStages.Skip(this, n);
    }

    @Override
    public DoubleStream takeWhile(DoublePredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        state.shortCircuit = true;
        return new DoubleStages.TakeWhile(this, predicate);
    }

    @Override
    public DoubleStream dropWhile(DoublePredicate predicate) {
        Objects.requireNonNull(predicate);
        link();
        return new DoubleStages.DropWhile(this, predicate);
    }

    // BaseStream

    /** Sets the flag isParallel() reports. Pipelines always run sequentially, which the API allows. */
    @Override
    public DoubleStream parallel() {
        state.parallel = true;
        return this;
    }

    @Override
    public DoubleStream sequential() {
        state.parallel = false;
        return this;
    }

    @Override
    public DoubleStream unordered() {
        unorder();
        return this;
    }

    @Override
    public DoubleStream onClose(Runnable closeHandler) {
        addCloseHandler(closeHandler);
        return this;
    }

    @Override
    public PrimitiveIterator.OfDouble iterator() {
        linkTerminal();
        Queue queue = new Queue();
        Cursor cursor = cursor(queue);
        return new PrimitiveIterator.OfDouble() {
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
            public double nextDouble() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return queue.poll();
            }

            @Override
            public void forEachRemaining(DoubleConsumer action) {
                // The two cases are described at ObjPipe's iterator.
                Objects.requireNonNull(action);
                if (used) {
                    while (hasNext()) {
                        action.accept(nextDouble());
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
            public void forEachRemaining(Consumer<? super Double> action) {
                Objects.requireNonNull(action);
                forEachRemaining((DoubleConsumer) action::accept);
            }
        };
    }

    @Override
    public Spliterator.OfDouble spliterator() {
        PrimitiveIterator.OfDouble it = iterator();
        Report report = new Report();
        return new Spliterator.OfDouble() {
            @Override
            public boolean tryAdvance(DoubleConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                if (!it.hasNext()) {
                    return false;
                }
                report.taken();
                action.accept(it.nextDouble());
                return true;
            }

            @Override
            public void forEachRemaining(DoubleConsumer action) {
                Objects.requireNonNull(action);
                report.start();
                it.forEachRemaining((DoubleConsumer) item -> {
                    report.taken();
                    action.accept(item);
                });
            }

            @Override
            public void forEachRemaining(Consumer<? super Double> action) {
                Objects.requireNonNull(action);
                forEachRemaining((DoubleConsumer) action::accept);
            }

            @Override
            public Spliterator.OfDouble trySplit() {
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
            public Comparator<? super Double> getComparator() {
                return (Comparator<? super Double>) report.comparator();
            }
        };
    }

    // Terminal operations

    @Override
    public void forEach(DoubleConsumer action) {
        link();
        if (action == null) {
            forEachNull();
            return;
        }
        requireSourceOpen();
        push(new DoubleReceiver() {
            @Override
            public boolean take(double item) {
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
    public void forEachOrdered(DoubleConsumer action) {
        forEach(action);
    }

    @Override
    public double[] toArray() {
        linkTerminal();
        long size = knownSize();
        Gather g = new Gather(size >= 0 && size < Integer.MAX_VALUE - 8 ? (int) size : 10);
        push(g);
        return g.n == g.items.length ? g.items : Arrays.copyOf(g.items, g.n);
    }

    @Override
    public double reduce(double identity, DoubleBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Fold f = new Fold(identity, op);
        push(f);
        return f.result;
    }

    @Override
    public OptionalDouble reduce(DoubleBinaryOperator op) {
        Objects.requireNonNull(op);
        linkTerminal();
        Reduce r = new Reduce(op);
        push(r);
        return r.seen ? OptionalDouble.of(r.result) : OptionalDouble.empty();
    }

    @Override
    public <R> R collect(Supplier<R> supplier, ObjDoubleConsumer<R> accumulator, BiConsumer<R, R> combiner) {
        Objects.requireNonNull(supplier);
        Objects.requireNonNull(accumulator);
        Objects.requireNonNull(combiner);
        linkTerminal();
        R container = supplier.get();
        push(new DoubleReceiver() {
            @Override
            public boolean take(double item) {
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
    public double sum() {
        linkTerminal();
        Sum s = new Sum();
        push(s);
        return s.result();
    }

    @Override
    public OptionalDouble min() {
        return reduce(Math::min);
    }

    @Override
    public OptionalDouble max() {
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
        DoubleSummaryStatistics stats = summaryStatistics();
        return stats.getCount() == 0 ? OptionalDouble.empty() : OptionalDouble.of(stats.getAverage());
    }

    @Override
    public DoubleSummaryStatistics summaryStatistics() {
        linkTerminal();
        DoubleSummaryStatistics stats = new DoubleSummaryStatistics();
        push(new DoubleReceiver() {
            @Override
            public boolean take(double item) {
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
    private boolean exists(DoublePredicate predicate, boolean outcome) {
        Objects.requireNonNull(predicate);
        linkTerminal();
        state.shortCircuit = true;
        Search search = new Search(predicate, outcome);
        push(search);
        return search.found;
    }

    @Override
    public boolean anyMatch(DoublePredicate predicate) {
        return exists(predicate, true);
    }

    @Override
    public boolean allMatch(DoublePredicate predicate) {
        return !exists(predicate, false);
    }

    @Override
    public boolean noneMatch(DoublePredicate predicate) {
        return !exists(predicate, true);
    }

    @Override
    public OptionalDouble findFirst() {
        linkTerminal();
        state.shortCircuit = true;
        First f = new First();
        push(f);
        return f.found ? OptionalDouble.of(f.item) : OptionalDouble.empty();
    }

    @Override
    public OptionalDouble findAny() {
        return findFirst();
    }

    // Terminal receivers

    private static final class Gather implements DoubleReceiver {
        double[] items;
        int n;

        Gather(int capacity) {
            items = new double[capacity];
        }

        @Override
        public boolean take(double item) {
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

    private static final class Fold implements DoubleReceiver {
        private final DoubleBinaryOperator op;
        double result;

        Fold(double identity, DoubleBinaryOperator op) {
            this.result = identity;
            this.op = op;
        }

        @Override
        public boolean take(double item) {
            result = op.applyAsDouble(result, item);
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Reduce implements DoubleReceiver {
        private final DoubleBinaryOperator op;
        boolean seen;
        double result;

        Reduce(DoubleBinaryOperator op) {
            this.op = op;
        }

        @Override
        public boolean take(double item) {
            if (seen) {
                result = op.applyAsDouble(result, item);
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

    /** Sums as DoubleSummaryStatistics does: Kahan's compensation, with the plain sum when that is NaN. */
    private static final class Sum implements DoubleReceiver {
        private double sum;
        private double overshoot;
        private double plainSum;

        @Override
        public boolean take(double item) {
            plainSum += item;
            // Kahan's step, as DoubleSummaryStatistics takes it.
            double corrected = item - overshoot;
            double next = sum + corrected;
            overshoot = (next - sum) - corrected;
            sum = next;
            return true;
        }

        double result() {
            return Double.isNaN(sum) ? plainSum : sum;
        }

        @Override
        public void done() {
        }
    }

    private static final class Count implements DoubleReceiver {
        long n;

        @Override
        public boolean take(double item) {
            n++;
            return true;
        }

        @Override
        public void done() {
        }
    }

    private static final class Search implements DoubleReceiver {
        private final DoublePredicate predicate;
        private final boolean outcome;
        boolean found;

        Search(DoublePredicate predicate, boolean outcome) {
            this.predicate = predicate;
            this.outcome = outcome;
        }

        @Override
        public boolean take(double item) {
            found = predicate.test(item) == outcome;
            return !found;
        }

        /** A mapMulti mapper can emit after the answer is known; the predicate is then left alone. */
        @Override
        public boolean offer(double item) {
            return !found && take(item);
        }

        @Override
        public void done() {
        }
    }

    private static final class First implements DoubleReceiver {
        boolean found;
        double item;

        @Override
        public boolean take(double item) {
            found = true;
            this.item = item;
            return false;
        }

        @Override
        public boolean offer(double item) {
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
    private static final class Queue implements DoubleReceiver {
        /** Where the values go instead of being held, during a forEachRemaining. */
        DoubleConsumer direct;

        private double[] items = new double[0];
        private int head;
        private int size;

        @Override
        public boolean take(double item) {
            if (direct != null) {
                direct.accept(item);
                return true;
            }
            if (size == items.length) {
                double[] grown = new double[Math.max(4, items.length * 2)];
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

        double poll() {
            double item = items[head];
            head = (head + 1) % items.length;
            size--;
            return item;
        }
    }
}
