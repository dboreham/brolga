package java.util.concurrent;

import java.util.Objects;

/**
 * A {@code Callable} or {@code Runnable} run once, whose outcome threads can wait for.
 *
 * <p>The state leaves {@code RUNNING} once, in {@link #set}, {@link #setException} or
 * {@link #cancel}, with the result or the failure already in place. Then the callable is let go,
 * the waiting threads are readied and {@link #done} is called. {@code run} leaves its thread's
 * interrupt status alone, so what {@code cancel(true)} sets stays after it returns. What a
 * program sees of these steps is the JVM's, by the probe
 * tests/probes/rewrite/FutureTaskProbe.java, but for the callable: the JVM lets go of it only
 * after {@code done}.
 *
 * <p>The class reads its own state and never asks {@code isDone}, {@code isCancelled} or
 * {@code state}, which a subclass can override. By probe
 * (tests/probes/rewrite/ThreeBodiesProbe.java) such an override changes neither when
 * {@code get} returns nor what it gives.
 */
public class FutureTask<V> implements RunnableFuture<V> {
    private State state = State.RUNNING;
    /** Of a task in state {@code SUCCESS}. */
    private V result;
    /** Of a task in state {@code FAILED}. */
    private Throwable failure;
    /** Null once the task is done. */
    private Callable<V> callable;
    /** The thread inside {@link #execute}, which is what {@code cancel(true)} interrupts. */
    private Thread runner;
    /** Made by the first thread that waits. */
    private Completions waiters;

    public FutureTask(Callable<V> callable) {
        this.callable = Objects.requireNonNull(callable);
    }

    public FutureTask(Runnable runnable, V result) {
        this(Executors.callable(runnable, result));
    }

    @Override
    public boolean isCancelled() {
        return state == State.CANCELLED;
    }

    @Override
    public boolean isDone() {
        return state != State.RUNNING;
    }

    /**
     * The task is cancelled before its thread is interrupted, so the thread's class sees it so.
     * What that class throws reaches the caller, after the waiting threads and {@code done} have
     * had their turn.
     */
    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        if (state != State.RUNNING) {
            return false;
        }
        state = State.CANCELLED;
        try {
            if (mayInterruptIfRunning && runner != null) {
                runner.interrupt();
            }
        } finally {
            finish();
        }
        return true;
    }

    @Override
    public V get() throws InterruptedException, ExecutionException {
        if (state == State.RUNNING) {
            waiters().await(this, false, 0);
        }
        return outcome();
    }

    /** The unit is used before the state is looked at, so a null one throws on a done task too. */
    @Override
    public V get(long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        long nanos = unit.toNanos(timeout);
        if (state == State.RUNNING) {
            waiters().await(this, true, nanos);
            if (state == State.RUNNING) {
                throw new TimeoutException();
            }
        }
        return outcome();
    }

    /**
     * What a task that is done gives, as {@link Future} documents for each state. By the same
     * probe every call throws a new exception, a cancellation has no message and no cause, and a
     * failure set as null is an {@code ExecutionException} without a cause.
     */
    private V outcome() throws ExecutionException {
        return switch (state) {
            case SUCCESS -> result;
            case FAILED -> throw new ExecutionException(failure);
            case CANCELLED -> throw new CancellationException();
            case RUNNING -> throw new AssertionError("a task that is running has no outcome");
        };
    }

    @Override
    public State state() {
        return state;
    }

    protected void done() {
    }

    protected void set(V v) {
        if (state == State.RUNNING) {
            result = v;
            state = State.SUCCESS;
            finish();
        }
    }

    protected void setException(Throwable t) {
        if (state == State.RUNNING) {
            failure = t;
            state = State.FAILED;
            finish();
        }
    }

    @Override
    public void run() {
        execute(true);
    }

    /** Runs the task without setting a result, and returns whether it may run again. */
    protected boolean runAndReset() {
        return execute(false);
    }

    /**
     * Calls the callable, unless the task is done or a call of it is under way. What it throws
     * goes to {@link #setException}; what it returns goes to {@link #set} if {@code keep}. True
     * when it returned and the task is still not done. What {@code set} or {@code done} throws is
     * not the task's failure and reaches the caller.
     */
    private boolean execute(boolean keep) {
        if (state != State.RUNNING || runner != null) {
            return false;
        }
        runner = Thread.currentThread();
        try {
            V value;
            try {
                value = callable.call();
            } catch (Throwable thrown) {
                setException(thrown);
                return false;
            }
            if (keep) {
                set(value);
            }
            return state == State.RUNNING;
        } finally {
            runner = null;
        }
    }

    @Override
    public String toString() {
        String status = switch (state) {
            case RUNNING -> "Not completed, task = " + callable;
            case SUCCESS -> "Completed normally";
            case FAILED -> "Completed exceptionally: " + failure;
            case CANCELLED -> "Cancelled";
        };
        return super.toString() + "[" + status + "]";
    }

    private Completions waiters() {
        if (waiters == null) {
            waiters = new Completions();
        }
        return waiters;
    }

    /** What follows the change of state. */
    private void finish() {
        callable = null;
        if (waiters != null) {
            waiters.fireAll();
        }
        done();
    }
}
