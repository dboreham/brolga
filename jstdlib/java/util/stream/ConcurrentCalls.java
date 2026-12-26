package java.util.stream;

import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;

/**
 * The calls of one mapConcurrent evaluation that have not been pushed, oldest first. A call's
 * failure surfaces when it is the oldest. Waiting ignores interrupts and restores the status.
 */
final class ConcurrentCalls<R> {
    private final ArrayDeque<Call<R>> calls = new ArrayDeque<>();

    private static final class Call<R> {
        final FutureTask<R> result;
        final Thread thread;

        Call(FutureTask<R> result) {
            this.result = result;
            this.thread = Thread.ofVirtual().start(result);
        }

        /**
         * What the finished call returned. What it threw is thrown here, inside a
         * RuntimeException if it is not one.
         */
        R outcome() {
            if (result.state() == Future.State.FAILED) {
                Throwable failure = result.exceptionNow();
                throw failure instanceof RuntimeException unchecked ? unchecked : new RuntimeException(failure);
            }
            return result.resultNow();
        }
    }

    void start(Callable<R> call) {
        calls.add(new Call<>(new FutureTask<>(call)));

        // Threads take turns, so without this a new call would not run until a result is waited
        // for, and a large limit over an endless source would push nothing.
        Thread.yield();
    }

    /**
     * Pushes the results that are ready from the oldest on, and waits for the oldest while more
     * than {@code keep} calls are held. Returns false when the downstream wants no more. On that,
     * and on a failure, the calls left are cancelled.
     */
    boolean push(int keep, Gatherer.Downstream<? super R> downstream) {
        boolean wanted;
        try {
            wanted = pushInOrder(keep, downstream);
        } catch (Throwable failure) {
            cancel();
            throw failure;
        }
        if (!wanted) {
            cancel();
        }
        return wanted;
    }

    private boolean pushInOrder(int keep, Gatherer.Downstream<? super R> downstream) {
        boolean interrupted = false;
        try {
            while (calls.size() > keep || !calls.isEmpty() && calls.peek().result.isDone()) {
                Call<R> oldest = calls.remove();
                interrupted |= awaitEnd(oldest.thread);
                if (!downstream.push(oldest.outcome())) {
                    return false;
                }
            }
            return true;
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Interrupts the calls still running and waits for their threads to end. */
    void cancel() {
        for (Call<R> call : calls) {
            call.result.cancel(true);
        }
        boolean interrupted = false;
        for (Call<R> call : calls) {
            interrupted |= awaitEnd(call.thread);
        }
        calls.clear();
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Returns once the thread has ended, and says whether an interrupt arrived while waiting. A
     * thread that has ended already leaves the interrupt status as it is.
     */
    private static boolean awaitEnd(Thread thread) {
        boolean interrupted = false;
        while (thread.isAlive()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        return interrupted;
    }
}
