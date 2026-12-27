package java.util.stream;

import java.util.Comparator;
import java.util.Objects;
import java.util.Spliterator;

/**
 * What every kind of stage shares: the rule that a stage accepts one operation, closing, and what
 * its spliterator reports.
 *
 * <p>As on the JVM, a second operation on a stage, or any after close, throws
 * IllegalStateException. Closing the source stage makes a terminal operation on any stage derived
 * from it throw. Arguments are checked before the stage counts as used and before the source's
 * state, except by forEach, forEachOrdered, toArray, sorted(Comparator) and onClose (fixture
 * StreamState).
 *
 * <p>The characteristics, estimates and comparators come from JVM probes (fixtures
 * StreamSpliterators and CollectionSpliterators). A stream() of a collection reports what its
 * __jrtCharacteristics() does.
 */
abstract class Pipe {
    static final String USED = "stream has already been operated upon or closed";
    static final String SOURCE_CLOSED = "source already consumed or closed";

    /** The characteristics one stage can pass to the next. SIZED follows knownSize() instead. */
    static final int PASSED_ON = Spliterator.ORDERED | Spliterator.DISTINCT | Spliterator.SORTED
            | Spliterator.SUBSIZED;

    /** What map and its like keep, as their elements are new values. */
    static final int MAPPED = Spliterator.ORDERED | Spliterator.SUBSIZED;

    /** An array whose elements the stream was given: Stream.of and Arrays.stream. */
    static final int VALUES = Spliterator.ORDERED | Spliterator.IMMUTABLE | Spliterator.SUBSIZED;

    /** A range of ints or longs. */
    static final int RANGE = VALUES | Spliterator.DISTINCT | Spliterator.SORTED | Spliterator.NONNULL;

    /** A receiver that passes a nested pipeline's elements on. */
    abstract static class Forwarding {
        /** The receiver behind this one takes no more. */
        boolean stopped;
    }

    final PipeState state;
    private final boolean isSource;
    /** The stage this one reads, null for a source. */
    final Pipe upstream;
    private boolean used;
    private boolean unordered;

    /** A source. */
    Pipe() {
        this.state = new PipeState();
        this.isSource = true;
        this.upstream = null;
    }

    /** A stage that reads upstream. */
    Pipe(Pipe upstream) {
        this.state = upstream.state;
        this.isSource = false;
        this.upstream = upstream;
    }

    /** Tells the gathering stages of a pipeline that concat reads as a half what reads it. */
    void readByConcat(Forwarding reader) {
        if (upstream != null) {
            upstream.readByConcat(reader);
        }
    }

    /**
     * This stage's characteristics, without SIZED. A stage keeps what the one before passes on
     * unless it says otherwise. A source with no stage on it may report more than can be passed on.
     */
    int ownCharacteristics() {
        return upstream.passedOn();
    }

    /** ownCharacteristics() after unordered(), which also drops SORTED from an ordered stream. */
    final int characteristics() {
        int c = ownCharacteristics();
        if (unordered && (c & Spliterator.ORDERED) != 0) {
            return c & (Spliterator.DISTINCT | Spliterator.SUBSIZED);
        }
        return c;
    }

    /** What a stage on this one starts from. SORTED passes on only for natural order. */
    final int passedOn() {
        int c = characteristics() & PASSED_ON;
        if ((c & Spliterator.SORTED) != 0 && comparator() != null) {
            c &= ~Spliterator.SORTED;
        }
        return c;
    }

    /**
     * Whether a natural sorted() on this stage passes the elements on as they come. This is not the
     * SORTED a spliterator reports: unordered() keeps it (fixture StreamStageOrder).
     */
    boolean inNaturalOrder() {
        return false;
    }

    /** Whether this stage is a limit(0). */
    boolean isLimitZero() {
        return false;
    }

    /** Whether this stage holds every element back until its source has ended. */
    boolean isBarrier() {
        return false;
    }

    /** The comparator SORTED refers to, null for natural order. */
    Comparator<?> comparator() {
        return null;
    }

    /** The source's guess at its size, which a spliterator reports when it has no exact one. */
    long estimate() {
        if (upstream != null) {
            return upstream.estimate();
        }
        long n = knownSize();
        return n < 0 ? Long.MAX_VALUE : n;
    }

    final void unorder() {
        unordered = true;
    }

    /** Whether unordered() changed what this stage reports. */
    final boolean unorderedChanged() {
        return characteristics() != ownCharacteristics();
    }

    /** The number of elements, read when the terminal operation starts; -1 when only traversal tells. */
    abstract long knownSize();

    /**
     * Binds the source to what it holds now. By the Spliterator documentation, a late-binding
     * spliterator does that at its first query for the size.
     */
    void bindSource() {
        if (upstream != null) {
            upstream.bindSource();
        }
    }

    /**
     * What concat does to a half as it is built. The JVM asks each half's size then, which binds a
     * late-binding source under any stages (fixture ConcatBinding).
     */
    void bindAsHalf() {
        if (upstream != null) {
            upstream.bindAsHalf();
        } else {
            bindSource();
        }
    }

    /** Marks this stage used by an operation, or throws if it already was. */
    final void link() {
        if (used) {
            throw new IllegalStateException(USED);
        }
        used = true;
    }

    /** Marks this stage used by a terminal operation, which also needs the source open. */
    final void linkTerminal() {
        link();
        requireSourceOpen();
    }

    /** Checks limit's argument and marks this stage used; the pipeline can then stop early. */
    final void linkLimit(long maxSize) {
        if (maxSize < 0) {
            throw new IllegalArgumentException(Long.toString(maxSize));
        }
        link();
        state.shortCircuit = true;
    }

    /** Checks skip's argument and marks this stage used. */
    final void linkSkip(long n) {
        if (n < 0) {
            throw new IllegalArgumentException(Long.toString(n));
        }
        link();
    }

    /**
     * A sort that has to hold its input refuses a known size no array can have, before anything is
     * read. The bound and the message are the JVM's (fixture RandomStreamSorted).
     */
    static void requireArraySize(Pipe up) {
        if (up.state.pastArraySize && up.knownSize() >= PipeState.ARRAY_BOUND) {
            throw new IllegalArgumentException("Stream size exceeds max array size");
        }
    }

    /** Whether a concat input holds such a source. */
    static boolean pastArraySize(Object input) {
        return input instanceof Pipe pipe && pipe.state.pastArraySize;
    }

    /** The size after limit(max), from the size before it; -1 stays unknown. */
    static long limitedSize(long size, long max) {
        return size < 0 ? -1 : Math.min(size, max);
    }

    /** The size after skip(n), from the size before it; -1 stays unknown. */
    static long skippedSize(long size, long n) {
        return size < 0 ? -1 : Math.max(0, size - n);
    }

    /**
     * What this stage's spliterator reports. The size is asked of the pipeline until traversal starts,
     * so a source changed before then counts, and is counted down from there.
     */
    final class Report {
        private boolean started;
        private long left;

        /** The number of elements left, or -1 when only traversal tells. */
        private long left() {
            return started ? left : knownSize();
        }

        /** Called before each element is read. */
        void start() {
            if (!started) {
                left = knownSize();
                started = true;
            }
        }

        /** Called for each element handed out. */
        void taken() {
            if (left > 0) {
                left--;
            }
        }

        long estimate() {
            if (!started) {
                bindSource();
            }
            long n = left();
            return n < 0 ? Pipe.this.estimate() : n;
        }

        int characteristics() {
            int c = Pipe.this.characteristics();
            return left() < 0 ? c & ~Spliterator.SUBSIZED : c | Spliterator.SIZED;
        }

        /** getComparator(), which only a SORTED spliterator answers. */
        Comparator<?> comparator() {
            if ((Pipe.this.characteristics() & Spliterator.SORTED) == 0) {
                throw new IllegalStateException();
            }
            return Pipe.this.comparator();
        }
    }

    /** Lets this nested pipeline stop early when the pipeline reading it can. */
    final void readBy(PipeState reader) {
        state.shortCircuit |= reader.shortCircuit;
    }

    final void requireSourceOpen() {
        if (state.sourceClosed) {
            throw new IllegalStateException(SOURCE_CLOSED);
        }
    }

    /**
     * forEach(null) on this stage, which the JVM refuses at once. A source made from a spliterator
     * hands the null on instead, so the spliterator decides (fixture StreamState).
     */
    void forEachNull() {
        throw new NullPointerException();
    }

    final void addCloseHandler(Runnable handler) {
        if (used) {
            throw new IllegalStateException(USED);
        }
        Objects.requireNonNull(handler);
        state.addHandler(handler);
    }

    public boolean isParallel() {
        return state.parallel;
    }

    public void close() {
        used = true;
        if (isSource) {
            state.sourceClosed = true;
        }
        state.runHandlers();
    }
}
