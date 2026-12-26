package java.util.concurrent;

import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * A future completed by a call, with stages that run when it completes, on the thread that
 * completes it unless they are {@code Async}; {@link Completions#fireAll} has their order. No
 * thread is preempted, so a method holds together up to its next call that can switch.
 */
public class CompletableFuture<T> implements Future<T>, CompletionStage<T> {
    /** The outcome of a future that completed with null. */
    private static final Object NIL = new Object();

    /** The outcome of a future that completed exceptionally. */
    private static final class Failure {
        final Throwable thrown;

        Failure(Throwable thrown) {
            this.thrown = thrown;
        }
    }

    /** Null until the future completes, then {@code NIL}, a value or a {@code Failure}. */
    private Object outcome;
    /** Made by the first stage or waiting thread. */
    private Completions completions;

    /** What a stage does once its source is done: the outcome of its future. */
    private interface Step {
        /** Returns null when something else completes the stage's future later. */
        Object run() throws Throwable;
    }

    private static final class Stage extends Completion {
        private final CompletableFuture<?> target;
        private final Executor executor;
        private final Step step;

        Stage(CompletableFuture<?> target, Executor executor, Step step) {
            this.target = target;
            this.executor = executor;
            this.step = step;
        }

        @Override
        Completions fire() {
            if (target.outcome != null) {
                return null;
            }
            if (executor == null) {
                return run();
            }
            try {
                executor.execute(() -> {
                    Completions then = run();
                    if (then != null) {
                        then.fireAll();
                    }
                });
            } catch (Throwable thrown) {
                return target.settle(wrapped(thrown));
            }
            return null;
        }

        private Completions run() {
            if (target.outcome != null) {
                return null;
            }
            Object result;
            try {
                result = step.run();
            } catch (Throwable thrown) {
                result = wrapped(thrown);
            }
            return result == null ? null : target.settle(result);
        }
    }

    public CompletableFuture() {
    }

    public static <U> CompletableFuture<U> completedFuture(U value) {
        CompletableFuture<U> future = new CompletableFuture<>();
        future.outcome = encode(value);
        return future;
    }

    public static <U> CompletableFuture<U> failedFuture(Throwable ex) {
        CompletableFuture<U> future = new CompletableFuture<>();
        future.outcome = new Failure(Objects.requireNonNull(ex));
        return future;
    }

    public static <U> CompletionStage<U> completedStage(U value) {
        MinimalStage<U> stage = new MinimalStage<>();
        ((CompletableFuture<U>) stage).outcome = encode(value);
        return stage;
    }

    public static <U> CompletionStage<U> failedStage(Throwable ex) {
        MinimalStage<U> stage = new MinimalStage<>();
        ((CompletableFuture<U>) stage).outcome = new Failure(Objects.requireNonNull(ex));
        return stage;
    }

    public static <U> CompletableFuture<U> supplyAsync(Supplier<U> supplier) {
        return supplyAsync(supplier, CommonPool.INSTANCE);
    }

    public static <U> CompletableFuture<U> supplyAsync(Supplier<U> supplier, Executor executor) {
        CompletableFuture<U> future = new CompletableFuture<>();
        future.submit(executor, supplier);
        return future;
    }

    public static CompletableFuture<Void> runAsync(Runnable runnable) {
        return runAsync(runnable, CommonPool.INSTANCE);
    }

    public static CompletableFuture<Void> runAsync(Runnable runnable, Executor executor) {
        Objects.requireNonNull(runnable);
        return supplyAsync(() -> {
            runnable.run();
            return null;
        }, executor);
    }

    /** Runs {@code supplier} on {@code executor} to complete this; a refusal is thrown. */
    private void submit(Executor executor, Supplier<? extends T> supplier) {
        Objects.requireNonNull(executor);
        Objects.requireNonNull(supplier);
        executor.execute(() -> {
            if (outcome != null) {
                return;
            }
            Object result;
            try {
                result = encode(supplier.get());
            } catch (Throwable thrown) {
                result = wrapped(thrown);
            }
            fire(settle(result));
        });
    }

    public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier) {
        return completeAsync(supplier, defaultExecutor());
    }

    public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier, Executor executor) {
        submit(executor, supplier);
        return this;
    }

    public static CompletableFuture<Void> allOf(CompletableFuture<?>... cfs) {
        // The sources are copied one by one, so that a null anywhere leaves none with a dependent.
        CompletableFuture<?>[] sources = new CompletableFuture<?>[cfs.length];
        for (int i = 0; i < sources.length; i++) {
            sources[i] = Objects.requireNonNull(cfs[i]);
        }
        CompletableFuture<Void> all = new CompletableFuture<>();
        all.awaitAll(sources);
        return all;
    }

    /** Completes this when the last source does. */
    private void awaitAll(CompletableFuture<?>[] sources) {
        if (sources.length == 0) {
            fire(settle(NIL));
            return;
        }
        // Sources before this index are done. Shared, so all the looks together pass them once.
        int[] done = new int[1];
        Step step = () -> {
            while (done[0] < sources.length && sources[done[0]].outcome != null) {
                done[0]++;
            }
            if (done[0] < sources.length) {
                return null;
            }
            for (CompletableFuture<?> source : sources) {
                if (source.outcome instanceof Failure) {
                    return propagated(source.outcome);
                }
            }
            return NIL;
        };
        for (CompletableFuture<?> source : sources) {
            source.then(new Stage(this, null, step));
        }
    }

    public static CompletableFuture<Object> anyOf(CompletableFuture<?>... cfs) {
        CompletableFuture<Object> any = new CompletableFuture<>();
        CompletableFuture<?>[] sources = cfs.clone();
        // A source that is done settles the result at once, and nothing is registered.
        for (CompletableFuture<?> source : sources) {
            if (source.outcome != null) {
                any.outcome = propagated(source.outcome);
                return any;
            }
        }
        for (CompletableFuture<?> source : sources) {
            Objects.requireNonNull(source);
        }
        for (CompletableFuture<?> source : sources) {
            source.then(new Stage(any, null, () -> propagated(source.outcome)));
        }
        return any;
    }

    @Override
    public boolean isDone() {
        return outcome != null;
    }

    public boolean isCompletedExceptionally() {
        return outcome instanceof Failure;
    }

    @Override
    public boolean isCancelled() {
        return outcome instanceof Failure
                && ((Failure) outcome).thrown instanceof CancellationException;
    }

    public boolean complete(T value) {
        return completeWith(encode(value));
    }

    public boolean completeExceptionally(Throwable ex) {
        Objects.requireNonNull(ex);
        return completeWith(new Failure(ex));
    }

    @Override
    public boolean cancel(boolean mayInterruptIfRunning) {
        completeWith(new Failure(new CancellationException()));
        return isCancelled();
    }

    /**
     * Sets the outcome unless there is one, and returns whether it did. Either way it then runs
     * what is pending, as the JDK's futures are seen to.
     */
    private boolean completeWith(Object result) {
        boolean first = outcome == null;
        settle(result);
        fire(completions);
        return first;
    }

    public void obtrudeValue(T value) {
        outcome = encode(value);
        fire(completions);
    }

    public void obtrudeException(Throwable ex) {
        outcome = new Failure(Objects.requireNonNull(ex));
        fire(completions);
    }

    @Override
    public T get() throws InterruptedException, ExecutionException {
        if (outcome == null) {
            completions().await(this, false, 0);
        }
        return reportForGet();
    }

    @Override
    public T get(long timeout, TimeUnit unit)
            throws InterruptedException, ExecutionException, TimeoutException {
        Objects.requireNonNull(unit);
        if (outcome == null) {
            if (!completions().await(this, true, unit.toNanos(timeout))) {
                throw new TimeoutException();
            }
        }
        return reportForGet();
    }

    public T join() {
        if (outcome == null) {
            completions().awaitUninterruptibly(this);
        }
        return report("join");
    }

    public T getNow(T valueIfAbsent) {
        return outcome == null ? valueIfAbsent : report("getNow");
    }

    @Override
    public T resultNow() {
        if (outcome == null || outcome instanceof Failure) {
            throw new IllegalStateException();
        }
        return decode(outcome);
    }

    @Override
    public Throwable exceptionNow() {
        if (!(outcome instanceof Failure) || isCancelled()) {
            throw new IllegalStateException();
        }
        Throwable thrown = ((Failure) outcome).thrown;
        if (thrown instanceof CompletionException && thrown.getCause() != null) {
            return thrown.getCause();
        }
        return thrown;
    }

    @Override
    public State state() {
        if (outcome == null) {
            return State.RUNNING;
        }
        if (!(outcome instanceof Failure)) {
            return State.SUCCESS;
        }
        return isCancelled() ? State.CANCELLED : State.FAILED;
    }

    public int getNumberOfDependents() {
        return completions == null ? 0 : completions.size();
    }

    public CompletableFuture<T> orTimeout(long timeout, TimeUnit unit) {
        Objects.requireNonNull(unit);
        if (outcome == null) {
            timeOut(Delayer.after(unit.toNanos(timeout),
                    () -> {
                        if (outcome == null) {
                            completeExceptionally(new TimeoutException());
                        }
                    }));
        }
        return this;
    }

    public CompletableFuture<T> completeOnTimeout(T value, long timeout, TimeUnit unit) {
        Objects.requireNonNull(unit);
        if (outcome == null) {
            timeOut(Delayer.after(unit.toNanos(timeout), () -> {
                if (outcome == null) {
                    complete(value);
                }
            }));
        }
        return this;
    }

    /** Drops {@code timeout} when this completes first. */
    private void timeOut(Delayer.Timeout timeout) {
        then(new Stage(new CompletableFuture<>(), null, () -> {
            Delayer.cancel(timeout);
            return NIL;
        }));
    }

    public Executor defaultExecutor() {
        return CommonPool.INSTANCE;
    }

    public <U> CompletableFuture<U> newIncompleteFuture() {
        return new CompletableFuture<>();
    }

    public CompletableFuture<T> copy() {
        CompletableFuture<T> copy = newIncompleteFuture();
        then(new Stage(copy, null, () -> propagated(outcome)));
        return copy;
    }

    public CompletionStage<T> minimalCompletionStage() {
        return followedBy(new MinimalStage<>());
    }

    /** Completes {@code follower} as this does, and returns it. */
    private CompletableFuture<T> followedBy(CompletableFuture<T> follower) {
        then(new Stage(follower, null, () -> propagated(outcome)));
        return follower;
    }

    @Override
    public CompletableFuture<T> toCompletableFuture() {
        return this;
    }

    /**
     * A future that offers only the methods of {@code CompletionStage}; the others throw
     * {@code UnsupportedOperationException}. Its dependents are of its kind, and
     * {@code toCompletableFuture} gives a future of its own that follows it.
     */
    private static final class MinimalStage<T> extends CompletableFuture<T> {
        @Override
        public <U> CompletableFuture<U> newIncompleteFuture() {
            return new MinimalStage<>();
        }

        @Override
        public CompletableFuture<T> toCompletableFuture() {
            return ((CompletableFuture<T>) this).followedBy(new CompletableFuture<>());
        }

        @Override
        public T get() {
            throw new UnsupportedOperationException();
        }

        @Override
        public T get(long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public T join() {
            throw new UnsupportedOperationException();
        }

        @Override
        public T getNow(T valueIfAbsent) {
            throw new UnsupportedOperationException();
        }

        @Override
        public T resultNow() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Throwable exceptionNow() {
            throw new UnsupportedOperationException();
        }

        @Override
        public State state() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isDone() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isCompletedExceptionally() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isCancelled() {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean complete(T value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean completeExceptionally(Throwable ex) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void obtrudeValue(T value) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void obtrudeException(Throwable ex) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int getNumberOfDependents() {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<T> orTimeout(long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<T> completeOnTimeout(T value, long timeout, TimeUnit unit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier) {
            throw new UnsupportedOperationException();
        }

        @Override
        public CompletableFuture<T> completeAsync(Supplier<? extends T> supplier,
                Executor executor) {
            throw new UnsupportedOperationException();
        }
    }

    @Override
    public String toString() {
        String state;
        if (outcome == null) {
            int dependents = completions == null ? 0 : completions.size();
            state = dependents == 0 ? "Not completed"
                    : "Not completed, " + dependents + " dependents";
        } else if (outcome instanceof Failure) {
            state = "Completed exceptionally: " + ((Failure) outcome).thrown.getClass().getName();
        } else {
            state = "Completed normally";
        }
        return super.toString() + "[" + state + "]";
    }

    private static Object encode(Object value) {
        return value == null ? NIL : value;
    }

    @SuppressWarnings("unchecked")
    private static <V> V decode(Object outcome) {
        return outcome == NIL ? null : (V) outcome;
    }

    /** The outcome for a stage whose own code threw {@code thrown}. */
    private static Failure wrapped(Throwable thrown) {
        return new Failure(thrown instanceof CompletionException ? thrown
                : new CompletionException(textOf(thrown), thrown));
    }

    /**
     * The message of a wrapper around {@code thrown}, empty when its text cannot be had, so that
     * a future still completes.
     */
    private static String textOf(Throwable thrown) {
        try {
            return thrown.toString();
        } catch (Throwable alsoThrown) {
            return "";
        }
    }

    /** The outcome a dependent takes from a source: a failure is wrapped once. */
    private static Object propagated(Object outcome) {
        if (!(outcome instanceof Failure)) {
            return outcome;
        }
        Failure failure = (Failure) outcome;
        return failure.thrown instanceof CompletionException ? failure : wrapped(failure.thrown);
    }

    private T report(String call) {
        if (outcome instanceof Failure) {
            Throwable thrown = ((Failure) outcome).thrown;
            if (thrown instanceof CancellationException) {
                throw cancelled(call, thrown);
            }
            throw thrown instanceof CompletionException ? (CompletionException) thrown
                    : new CompletionException(textOf(thrown), thrown);
        }
        return decode(outcome);
    }

    private T reportForGet() throws ExecutionException {
        if (outcome instanceof Failure) {
            Throwable thrown = ((Failure) outcome).thrown;
            if (thrown instanceof CancellationException) {
                throw cancelled("get", thrown);
            }
            if (thrown instanceof CompletionException && thrown.getCause() != null) {
                thrown = thrown.getCause();
            }
            throw new ExecutionException(textOf(thrown), thrown);
        }
        return decode(outcome);
    }

    private static CancellationException cancelled(String call, Throwable cause) {
        CancellationException thrown = new CancellationException(call);
        thrown.initCause(cause);
        return thrown;
    }

    private Completions completions() {
        if (completions == null) {
            completions = new Completions();
        }
        return completions;
    }

    /**
     * Sets the outcome unless there is one, and returns the completions the caller is then to
     * fire, or null.
     */
    private Completions settle(Object result) {
        if (outcome != null) {
            return null;
        }
        outcome = result;
        return completions;
    }

    private static void fire(Completions settled) {
        if (settled != null) {
            settled.fireAll();
        }
    }

    /** Fires {@code stage} when this completes, or now if it has. */
    private void then(Stage stage) {
        if (outcome == null) {
            completions().add(stage);
        } else {
            fire(stage.fire());
        }
    }

    /** A stage that runs {@code step} on a value; a failure passes by it. */
    private <U> CompletableFuture<U> onSuccess(Executor executor, Step step) {
        CompletableFuture<U> target = newIncompleteFuture();
        then(new Stage(target, null, () -> {
            if (outcome instanceof Failure) {
                return propagated(outcome);
            }
            return handOn(target, executor, step);
        }));
        return target;
    }

    /** Runs {@code step} for {@code target} on {@code executor}, or here when it is null. */
    private static Object handOn(CompletableFuture<?> target, Executor executor, Step step)
            throws Throwable {
        if (executor == null) {
            return step.run();
        }
        fire(new Stage(target, executor, step).fire());
        return null;
    }

    /** A stage that runs {@code step} on any outcome. */
    private <U> CompletableFuture<U> onDone(Executor executor, Step step) {
        CompletableFuture<U> target = newIncompleteFuture();
        then(new Stage(target, executor, step));
        return target;
    }

    /** A stage that runs {@code step} once this and {@code other} both have a value. */
    private <U> CompletableFuture<U> onBoth(CompletableFuture<?> other, Executor executor,
            Step step) {
        CompletableFuture<U> target = newIncompleteFuture();
        boolean[] taken = new boolean[1];
        Step both = () -> {
            if (taken[0] || outcome == null || other.outcome == null) {
                return null;
            }
            taken[0] = true;
            if (outcome instanceof Failure) {
                return propagated(outcome);
            }
            if (other.outcome instanceof Failure) {
                return propagated(other.outcome);
            }
            return handOn(target, executor, step);
        };
        then(new Stage(target, null, both));
        other.then(new Stage(target, null, both));
        return target;
    }

    /** A step that takes the value of whichever source completed. */
    private interface ValueStep<V> {
        Object run(V value) throws Throwable;
    }

    /**
     * A stage that runs {@code step} once this or {@code other} is done, on this one's outcome when
     * both are.
     */
    private <U> CompletableFuture<U> onEither(CompletableFuture<?> other, Executor executor,
            ValueStep<T> step) {
        CompletableFuture<U> target = newIncompleteFuture();
        boolean[] taken = new boolean[1];
        Step either = () -> {
            if (taken[0]) {
                return null;
            }
            taken[0] = true;
            Object result = outcome != null ? outcome : other.outcome;
            if (result instanceof Failure) {
                return propagated(result);
            }
            return handOn(target, executor, () -> step.run(decode(result)));
        };
        then(new Stage(target, null, either));
        other.then(new Stage(target, null, either));
        return target;
    }

    private <U> CompletableFuture<U> apply(Executor executor, Function<? super T, ? extends U> fn) {
        Objects.requireNonNull(fn);
        return onSuccess(executor, () -> encode(fn.apply(decode(outcome))));
    }

    private CompletableFuture<Void> accept(Executor executor, Consumer<? super T> action) {
        Objects.requireNonNull(action);
        return onSuccess(executor, () -> {
            action.accept(decode(outcome));
            return NIL;
        });
    }

    private CompletableFuture<Void> run(Executor executor, Runnable action) {
        Objects.requireNonNull(action);
        return onSuccess(executor, () -> {
            action.run();
            return NIL;
        });
    }

    private <U, V> CompletableFuture<V> combine(CompletionStage<? extends U> other,
            Executor executor, BiFunction<? super T, ? super U, ? extends V> fn) {
        Objects.requireNonNull(fn);
        CompletableFuture<? extends U> second = other.toCompletableFuture();
        return onBoth(second, executor,
                () -> encode(fn.apply(decode(outcome), decode(second.outcome))));
    }

    private <U> CompletableFuture<Void> acceptBoth(CompletionStage<? extends U> other,
            Executor executor, BiConsumer<? super T, ? super U> action) {
        Objects.requireNonNull(action);
        CompletableFuture<? extends U> second = other.toCompletableFuture();
        return onBoth(second, executor, () -> {
            action.accept(decode(outcome), decode(second.outcome));
            return NIL;
        });
    }

    private CompletableFuture<Void> afterBoth(CompletionStage<?> other, Executor executor,
            Runnable action) {
        Objects.requireNonNull(action);
        return onBoth(other.toCompletableFuture(), executor, () -> {
            action.run();
            return NIL;
        });
    }

    private <U> CompletableFuture<U> either(CompletionStage<? extends T> other, Executor executor,
            Function<? super T, U> fn) {
        Objects.requireNonNull(fn);
        return onEither(other.toCompletableFuture(), executor,
                value -> encode(fn.apply(value)));
    }

    private CompletableFuture<Void> eitherAccept(CompletionStage<? extends T> other,
            Executor executor, Consumer<? super T> action) {
        Objects.requireNonNull(action);
        return onEither(other.toCompletableFuture(), executor, value -> {
            action.accept(value);
            return NIL;
        });
    }

    private CompletableFuture<Void> afterEither(CompletionStage<?> other, Executor executor,
            Runnable action) {
        Objects.requireNonNull(action);
        return onEither(other.toCompletableFuture(), executor, value -> {
            action.run();
            return NIL;
        });
    }

    /** Completes {@code target} as {@code stage} does; null while it has not. */
    private static <U> Object follow(CompletableFuture<?> target, CompletionStage<U> stage) {
        CompletableFuture<U> source = stage.toCompletableFuture();
        if (source.outcome != null) {
            return propagated(source.outcome);
        }
        source.then(new Stage(target, null, () -> propagated(source.outcome)));
        return null;
    }

    private <U> CompletableFuture<U> compose(Executor executor,
            Function<? super T, ? extends CompletionStage<U>> fn) {
        Objects.requireNonNull(fn);
        CompletableFuture<U> target = newIncompleteFuture();
        then(new Stage(target, null, () -> {
            if (outcome instanceof Failure) {
                return propagated(outcome);
            }
            return handOn(target, executor, () -> follow(target, fn.apply(decode(outcome))));
        }));
        return target;
    }

    private <U> CompletableFuture<U> handled(Executor executor,
            BiFunction<? super T, Throwable, ? extends U> fn) {
        Objects.requireNonNull(fn);
        return onDone(executor, () -> {
            boolean failed = outcome instanceof Failure;
            T value = failed ? null : decode(outcome);
            Throwable thrown = failed ? ((Failure) outcome).thrown : null;
            return encode(fn.apply(value, thrown));
        });
    }

    private CompletableFuture<T> observed(Executor executor,
            BiConsumer<? super T, ? super Throwable> action) {
        Objects.requireNonNull(action);
        return onDone(executor, () -> {
            boolean failed = outcome instanceof Failure;
            T value = failed ? null : decode(outcome);
            Throwable thrown = failed ? ((Failure) outcome).thrown : null;
            try {
                action.accept(value, thrown);
            } catch (Throwable also) {
                if (!failed) {
                    throw also;
                }
                if (also != thrown) {
                    thrown.addSuppressed(also);
                }
            }
            return propagated(outcome);
        });
    }

    private CompletableFuture<T> recover(Executor executor,
            Function<Throwable, ? extends T> fn) {
        Objects.requireNonNull(fn);
        CompletableFuture<T> target = newIncompleteFuture();
        then(new Stage(target, null, () -> {
            if (!(outcome instanceof Failure)) {
                return outcome;
            }
            Throwable thrown = ((Failure) outcome).thrown;
            return handOn(target, executor, () -> encode(fn.apply(thrown)));
        }));
        return target;
    }

    private CompletableFuture<T> recoverWith(Executor executor,
            Function<Throwable, ? extends CompletionStage<T>> fn) {
        Objects.requireNonNull(fn);
        CompletableFuture<T> target = newIncompleteFuture();
        then(new Stage(target, null, () -> {
            if (!(outcome instanceof Failure)) {
                return outcome;
            }
            Throwable thrown = ((Failure) outcome).thrown;
            return handOn(target, executor, () -> follow(target, fn.apply(thrown)));
        }));
        return target;
    }

    @Override
    public <U> CompletableFuture<U> thenApply(Function<? super T, ? extends U> fn) {
        return apply(null, fn);
    }

    @Override
    public <U> CompletableFuture<U> thenApplyAsync(Function<? super T, ? extends U> fn) {
        return apply(defaultExecutor(), fn);
    }

    @Override
    public <U> CompletableFuture<U> thenApplyAsync(
            Function<? super T, ? extends U> fn, Executor executor) {
        return apply(Objects.requireNonNull(executor), fn);
    }

    @Override
    public CompletableFuture<Void> thenAccept(Consumer<? super T> action) {
        return accept(null, action);
    }

    @Override
    public CompletableFuture<Void> thenAcceptAsync(Consumer<? super T> action) {
        return accept(defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<Void> thenAcceptAsync(Consumer<? super T> action, Executor executor) {
        return accept(Objects.requireNonNull(executor), action);
    }

    @Override
    public CompletableFuture<Void> thenRun(Runnable action) {
        return run(null, action);
    }

    @Override
    public CompletableFuture<Void> thenRunAsync(Runnable action) {
        return run(defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<Void> thenRunAsync(Runnable action, Executor executor) {
        return run(Objects.requireNonNull(executor), action);
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombine(
            CompletionStage<? extends U> other, BiFunction<? super T, ? super U, ? extends V> fn) {
        return combine(other, null, fn);
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombineAsync(
            CompletionStage<? extends U> other, BiFunction<? super T, ? super U, ? extends V> fn) {
        return combine(other, defaultExecutor(), fn);
    }

    @Override
    public <U, V> CompletableFuture<V> thenCombineAsync(
            CompletionStage<? extends U> other,
            BiFunction<? super T, ? super U, ? extends V> fn,
            Executor executor) {
        return combine(other, Objects.requireNonNull(executor), fn);
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBoth(
            CompletionStage<? extends U> other, BiConsumer<? super T, ? super U> action) {
        return acceptBoth(other, null, action);
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other, BiConsumer<? super T, ? super U> action) {
        return acceptBoth(other, defaultExecutor(), action);
    }

    @Override
    public <U> CompletableFuture<Void> thenAcceptBothAsync(
            CompletionStage<? extends U> other,
            BiConsumer<? super T, ? super U> action,
            Executor executor) {
        return acceptBoth(other, Objects.requireNonNull(executor), action);
    }

    @Override
    public CompletableFuture<Void> runAfterBoth(CompletionStage<?> other, Runnable action) {
        return afterBoth(other, null, action);
    }

    @Override
    public CompletableFuture<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action) {
        return afterBoth(other, defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<Void> runAfterBothAsync(
            CompletionStage<?> other, Runnable action, Executor executor) {
        return afterBoth(other, Objects.requireNonNull(executor), action);
    }

    @Override
    public <U> CompletableFuture<U> applyToEither(
            CompletionStage<? extends T> other, Function<? super T, U> fn) {
        return either(other, null, fn);
    }

    @Override
    public <U> CompletableFuture<U> applyToEitherAsync(
            CompletionStage<? extends T> other, Function<? super T, U> fn) {
        return either(other, defaultExecutor(), fn);
    }

    @Override
    public <U> CompletableFuture<U> applyToEitherAsync(
            CompletionStage<? extends T> other, Function<? super T, U> fn, Executor executor) {
        return either(other, Objects.requireNonNull(executor), fn);
    }

    @Override
    public CompletableFuture<Void> acceptEither(
            CompletionStage<? extends T> other, Consumer<? super T> action) {
        return eitherAccept(other, null, action);
    }

    @Override
    public CompletableFuture<Void> acceptEitherAsync(
            CompletionStage<? extends T> other, Consumer<? super T> action) {
        return eitherAccept(other, defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<Void> acceptEitherAsync(
            CompletionStage<? extends T> other, Consumer<? super T> action, Executor executor) {
        return eitherAccept(other, Objects.requireNonNull(executor), action);
    }

    @Override
    public CompletableFuture<Void> runAfterEither(CompletionStage<?> other, Runnable action) {
        return afterEither(other, null, action);
    }

    @Override
    public CompletableFuture<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action) {
        return afterEither(other, defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<Void> runAfterEitherAsync(
            CompletionStage<?> other, Runnable action, Executor executor) {
        return afterEither(other, Objects.requireNonNull(executor), action);
    }

    @Override
    public <U> CompletableFuture<U> thenCompose(
            Function<? super T, ? extends CompletionStage<U>> fn) {
        return compose(null, fn);
    }

    @Override
    public <U> CompletableFuture<U> thenComposeAsync(
            Function<? super T, ? extends CompletionStage<U>> fn) {
        return compose(defaultExecutor(), fn);
    }

    @Override
    public <U> CompletableFuture<U> thenComposeAsync(
            Function<? super T, ? extends CompletionStage<U>> fn, Executor executor) {
        return compose(Objects.requireNonNull(executor), fn);
    }

    @Override
    public <U> CompletableFuture<U> handle(BiFunction<? super T, Throwable, ? extends U> fn) {
        return handled(null, fn);
    }

    @Override
    public <U> CompletableFuture<U> handleAsync(BiFunction<? super T, Throwable, ? extends U> fn) {
        return handled(defaultExecutor(), fn);
    }

    @Override
    public <U> CompletableFuture<U> handleAsync(
            BiFunction<? super T, Throwable, ? extends U> fn, Executor executor) {
        return handled(Objects.requireNonNull(executor), fn);
    }

    @Override
    public CompletableFuture<T> whenComplete(BiConsumer<? super T, ? super Throwable> action) {
        return observed(null, action);
    }

    @Override
    public CompletableFuture<T> whenCompleteAsync(BiConsumer<? super T, ? super Throwable> action) {
        return observed(defaultExecutor(), action);
    }

    @Override
    public CompletableFuture<T> whenCompleteAsync(
            BiConsumer<? super T, ? super Throwable> action, Executor executor) {
        return observed(Objects.requireNonNull(executor), action);
    }

    @Override
    public CompletableFuture<T> exceptionallyCompose(
            Function<Throwable, ? extends CompletionStage<T>> fn) {
        return recoverWith(null, fn);
    }

    @Override
    public CompletableFuture<T> exceptionallyComposeAsync(
            Function<Throwable, ? extends CompletionStage<T>> fn) {
        return recoverWith(defaultExecutor(), fn);
    }

    @Override
    public CompletableFuture<T> exceptionallyComposeAsync(
            Function<Throwable, ? extends CompletionStage<T>> fn, Executor executor) {
        return recoverWith(Objects.requireNonNull(executor), fn);
    }

    @Override
    public CompletableFuture<T> exceptionally(Function<Throwable, ? extends T> fn) {
        return recover(null, fn);
    }

    @Override
    public CompletableFuture<T> exceptionallyAsync(Function<Throwable, ? extends T> fn) {
        return recover(defaultExecutor(), fn);
    }

    @Override
    public CompletableFuture<T> exceptionallyAsync(
            Function<Throwable, ? extends T> fn, Executor executor) {
        return recover(Objects.requireNonNull(executor), fn);
    }
}
