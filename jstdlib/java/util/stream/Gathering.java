package java.util.stream;

import java.util.Spliterator;

/**
 * The stage behind {@link Stream#gather}. A gatherer's state is made as the terminal operation
 * starts, before the source is read, and the stage nearest the source makes its own first. Below a
 * sorted that collects it is made when the first element arrives, or at the end. The JVM makes it
 * as sorted starts to pass elements on, so the two differ in order against a stage in between.
 */
final class Gathering<T, A, R> extends ObjStages.Stage<T, R> {
    private final Gatherer<? super T, A, R> gatherer;

    /** The sink of the next gathering stage down, which begins after this stage's. */
    private Sink<?, ?, ?> follower;

    /** The receiver of the concat that reads this pipeline as one of its halves, or null. */
    private Forwarding concatReader;

    Gathering(ObjPipe<T> up, Gatherer<? super T, A, R> gatherer) {
        super(up);
        this.gatherer = gatherer;
    }

    @Override
    void readByConcat(Forwarding reader) {
        concatReader = reader;
        super.readByConcat(reader);
    }

    @Override
    int ownCharacteristics() {
        return super.ownCharacteristics() & Spliterator.ORDERED;
    }

    /**
     * Two gatherers in a row run as one, as the first's andThen composes them: the second still
     * integrates what the first's finisher pushes after the stages below have stopped taking
     * elements.
     */
    @Override
    @SuppressWarnings("unchecked")
    public <S> Stream<S> gather(Gatherer<? super R, ?, S> next) {
        if (unorderedChanged()) {
            return super.gather(next);
        }
        Gatherer<T, ?, S> both = ((Gatherer<T, A, R>) gatherer).andThen(next);
        linkGather(both);
        return new Gathering<>(up, both);
    }

    @Override
    Sink<T, A, R> wrap(Receiver<? super R> r) {
        Sink<T, A, R> sink = new Sink<>(gatherer, r);
        sink.follower = follower;
        sink.below = follower;
        sink.concatReader = isBelowSorted() ? null : concatReader;
        sink.first = isFirst(sink);
        return sink;
    }

    /**
     * Whether no gathering stage or sorted stands between this stage and the source. A gathering
     * stage above with no sorted in between is told to begin {@code sink} after its own.
     */
    private boolean isFirst(Sink<?, ?, ?> sink) {
        for (Pipe p = upstream; p != null; p = p.upstream) {
            if (p instanceof Gathering<?, ?, ?> above) {
                above.follower = sink;
                return false;
            }
            if (p.isBarrier()) {
                return false;
            }
        }
        return true;
    }

    private boolean isBelowLimitZero() {
        for (Pipe p = upstream; p != null; p = p.upstream) {
            if (p.isLimitZero()) {
                return true;
            }
        }
        return false;
    }

    private boolean isBelowSorted() {
        for (Pipe p = upstream; p != null; p = p.upstream) {
            if (p.isBarrier()) {
                return true;
            }
        }
        return false;
    }

    @Override
    void push(Receiver<? super R> r) {
        Sink<T, A, R> sink = wrap(r);
        if (sink.first) {
            sink.begin();
        }
        up.push(sink);
    }

    @Override
    void pushNone(Receiver<? super R> r) {
        Sink<T, A, R> sink = wrap(r);
        // With a limit(0) upstream too, it is set by the first push (fixture StreamStageOrder).
        sink.untaken = true;
        sink.rejecting = !isBelowLimitZero();
        if (sink.first) {
            sink.begin();
        }
        up.pushNone(sink);
    }

    @Override
    Cursor cursor(Receiver<? super R> r) {
        Sink<T, A, R> sink = wrap(r);
        Cursor source = up.cursor(sink);
        if (!sink.first) {
            return source;
        }
        return () -> {
            sink.begin();
            return source.step();
        };
    }

    /** Runs one evaluation of the gatherer, and is the downstream it pushes to. */
    private static final class Sink<T, A, R> implements Receiver<T>, Gatherer.Downstream<R> {
        private final Gatherer<? super T, A, R> gatherer;
        private final Receiver<? super R> r;
        private Gatherer.Integrator<A, ? super T, R> integrator;
        private A state;
        private boolean begun;

        /** The integrator returned false. The finisher may still push. */
        private boolean stopped;

        /** The stages after this one take no more elements. */
        boolean rejecting;

        /** A limit(0) after this stage takes nothing, so any push ends in rejecting. */
        boolean untaken;

        boolean first;
        Sink<?, ?, ?> follower;

        /** The same sink as follower, which is kept here after it has begun. */
        Sink<?, ?, ?> below;

        /**
         * Set when this pipeline is half of a concat. The JVM pulls a half no further once that
         * concat's reader has stopped, so a half that has not begun to finish by then never does.
         * Below a sorted the JVM has already run the finisher, and this is null.
         */
        Forwarding concatReader;

        /** A gathering stage above has begun to finish this half, so this one finishes it too. */
        private boolean finishing;

        Sink(Gatherer<? super T, A, R> gatherer, Receiver<? super R> r) {
            this.gatherer = gatherer;
            this.r = r;
        }

        /** Does nothing after the first call. */
        @SuppressWarnings("unchecked")
        void begin() {
            if (!begun) {
                begun = true;
                integrator = (Gatherer.Integrator<A, ? super T, R>) gatherer.integrator();
                state = gatherer.initializer().get();
            }
            Sink<?, ?, ?> next = follower;
            if (next != null) {
                follower = null;
                next.begin();
            }
        }

        @Override
        public boolean take(T item) {
            begin();
            if (stopped || rejecting) {
                return false;
            }
            boolean more = integrator.integrate(state, item, this);
            stopped = !more && !(integrator instanceof Gatherer.Integrator.Greedy);
            return !stopped && !rejecting;
        }

        /**
         * The integrator gets every element of the mapper's call, also after it has returned false
         * or while the downstream rejects (probe MapMultiStops, "gather").
         */
        @Override
        public boolean offer(T item) {
            begin();
            if (!integrator.integrate(state, item, this) && !(integrator instanceof Gatherer.Integrator.Greedy)) {
                stopped = true;
            }
            return !stopped && !rejecting;
        }

        @Override
        public void done() {
            begin();
            if (concatReader == null || finishing || !concatReader.stopped) {
                if (below != null) {
                    below.finishing = true;
                }
                gatherer.finisher().accept(state, this);
            }
            r.done();
        }

        @Override
        public boolean push(R element) {
            if (!rejecting && (!r.take(element) || untaken)) {
                rejecting = true;
            }
            return !rejecting;
        }

        @Override
        public boolean isRejecting() {
            return rejecting;
        }
    }
}
