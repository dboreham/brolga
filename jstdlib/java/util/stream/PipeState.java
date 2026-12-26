package java.util.stream;

import java.util.ArrayList;

/** What every stage of one pipeline shares. */
final class PipeState {
    /** The source stage was closed, so no terminal operation may run. */
    boolean sourceClosed;

    /**
     * A stage or the terminal operation can stop before the source runs out. An ArrayList source
     * then checks for changes after every element instead of once at the end, as the JVM does.
     */
    boolean shortCircuit;

    /**
     * An unused iterator is being drained by forEachRemaining and no stage can stop early, so a
     * source checks for changes once, at its end (fixture CollectionWalkChanges).
     */
    boolean draining;

    /** What isParallel() reports. Pipelines always run sequentially. */
    boolean parallel;

    private ArrayList<Runnable> handlers;
    private boolean handlersRan;

    void addHandler(Runnable handler) {
        if (handlers == null) {
            handlers = new ArrayList<>();
        }
        handlers.add(handler);
    }

    /** Runs the close handlers once, in order. The first exception is rethrown, later ones suppressed. */
    void runHandlers() {
        if (handlersRan) {
            return;
        }
        handlersRan = true;
        if (handlers == null) {
            return;
        }
        Throwable first = null;
        for (Runnable handler : handlers) {
            try {
                handler.run();
            } catch (Throwable t) {
                if (first == null) {
                    first = t;
                } else if (first != t) {
                    first.addSuppressed(t);
                }
            }
        }
        if (first instanceof RuntimeException e) {
            throw e;
        }
        if (first != null) {
            throw (Error) first;
        }
    }
}
