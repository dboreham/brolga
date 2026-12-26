import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/** A program's own stage, which inherits the interface's default methods. */
public class CompletionStageDefaults {
    static final class Own<T> implements CompletionStage<T> {
        /** Whether the three methods that recovering uses write down their calls. */
        static boolean trace;

        private final CompletionStage<T> inner;

        Own(CompletionStage<T> inner) {
            this.inner = inner;
        }

        @Override
        public <U> CompletionStage<U> thenApply(Function<? super T, ? extends U> fn) {
            return new Own<>(inner.thenApply(fn));
        }

        @Override
        public <U> CompletionStage<U> thenApplyAsync(Function<? super T, ? extends U> fn) {
            return new Own<>(inner.thenApplyAsync(fn));
        }

        @Override
        public <U> CompletionStage<U> thenApplyAsync(Function<? super T, ? extends U> fn, Executor executor) {
            return new Own<>(inner.thenApplyAsync(fn, executor));
        }

        @Override
        public CompletionStage<Void> thenAccept(Consumer<? super T> action) {
            return new Own<>(inner.thenAccept(action));
        }

        @Override
        public CompletionStage<Void> thenAcceptAsync(Consumer<? super T> action) {
            return new Own<>(inner.thenAcceptAsync(action));
        }

        @Override
        public CompletionStage<Void> thenAcceptAsync(Consumer<? super T> action, Executor executor) {
            return new Own<>(inner.thenAcceptAsync(action, executor));
        }

        @Override
        public CompletionStage<Void> thenRun(Runnable action) {
            return new Own<>(inner.thenRun(action));
        }

        @Override
        public CompletionStage<Void> thenRunAsync(Runnable action) {
            return new Own<>(inner.thenRunAsync(action));
        }

        @Override
        public CompletionStage<Void> thenRunAsync(Runnable action, Executor executor) {
            return new Own<>(inner.thenRunAsync(action, executor));
        }

        @Override
        public <U, V> CompletionStage<V> thenCombine( CompletionStage<? extends U> other, BiFunction<? super T, ? super U, ? extends V> fn) {
            return new Own<>(inner.thenCombine(other, fn));
        }

        @Override
        public <U, V> CompletionStage<V> thenCombineAsync( CompletionStage<? extends U> other, BiFunction<? super T, ? super U, ? extends V> fn) {
            return new Own<>(inner.thenCombineAsync(other, fn));
        }

        @Override
        public <U, V> CompletionStage<V> thenCombineAsync( CompletionStage<? extends U> other, BiFunction<? super T, ? super U, ? extends V> fn, Executor executor) {
            return new Own<>(inner.thenCombineAsync(other, fn, executor));
        }

        @Override
        public <U> CompletionStage<Void> thenAcceptBoth( CompletionStage<? extends U> other, BiConsumer<? super T, ? super U> action) {
            return new Own<>(inner.thenAcceptBoth(other, action));
        }

        @Override
        public <U> CompletionStage<Void> thenAcceptBothAsync( CompletionStage<? extends U> other, BiConsumer<? super T, ? super U> action) {
            return new Own<>(inner.thenAcceptBothAsync(other, action));
        }

        @Override
        public <U> CompletionStage<Void> thenAcceptBothAsync( CompletionStage<? extends U> other, BiConsumer<? super T, ? super U> action, Executor executor) {
            return new Own<>(inner.thenAcceptBothAsync(other, action, executor));
        }

        @Override
        public CompletionStage<Void> runAfterBoth(CompletionStage<?> other, Runnable action) {
            return new Own<>(inner.runAfterBoth(other, action));
        }

        @Override
        public CompletionStage<Void> runAfterBothAsync(CompletionStage<?> other, Runnable action) {
            return new Own<>(inner.runAfterBothAsync(other, action));
        }

        @Override
        public CompletionStage<Void> runAfterBothAsync( CompletionStage<?> other, Runnable action, Executor executor) {
            return new Own<>(inner.runAfterBothAsync(other, action, executor));
        }

        @Override
        public <U> CompletionStage<U> applyToEither( CompletionStage<? extends T> other, Function<? super T, U> fn) {
            return new Own<>(inner.applyToEither(other, fn));
        }

        @Override
        public <U> CompletionStage<U> applyToEitherAsync( CompletionStage<? extends T> other, Function<? super T, U> fn) {
            return new Own<>(inner.applyToEitherAsync(other, fn));
        }

        @Override
        public <U> CompletionStage<U> applyToEitherAsync( CompletionStage<? extends T> other, Function<? super T, U> fn, Executor executor) {
            return new Own<>(inner.applyToEitherAsync(other, fn, executor));
        }

        @Override
        public CompletionStage<Void> acceptEither( CompletionStage<? extends T> other, Consumer<? super T> action) {
            return new Own<>(inner.acceptEither(other, action));
        }

        @Override
        public CompletionStage<Void> acceptEitherAsync( CompletionStage<? extends T> other, Consumer<? super T> action) {
            return new Own<>(inner.acceptEitherAsync(other, action));
        }

        @Override
        public CompletionStage<Void> acceptEitherAsync( CompletionStage<? extends T> other, Consumer<? super T> action, Executor executor) {
            return new Own<>(inner.acceptEitherAsync(other, action, executor));
        }

        @Override
        public CompletionStage<Void> runAfterEither(CompletionStage<?> other, Runnable action) {
            return new Own<>(inner.runAfterEither(other, action));
        }

        @Override
        public CompletionStage<Void> runAfterEitherAsync(CompletionStage<?> other, Runnable action) {
            return new Own<>(inner.runAfterEitherAsync(other, action));
        }

        @Override
        public CompletionStage<Void> runAfterEitherAsync( CompletionStage<?> other, Runnable action, Executor executor) {
            return new Own<>(inner.runAfterEitherAsync(other, action, executor));
        }

        @Override
        public <U> CompletionStage<U> thenCompose(Function<? super T, ? extends CompletionStage<U>> fn) {
            note("thenCompose");
            return new Own<>(inner.thenCompose(fn));
        }

        @Override
        public <U> CompletionStage<U> thenComposeAsync(Function<? super T, ? extends CompletionStage<U>> fn) {
            return new Own<>(inner.thenComposeAsync(fn));
        }

        @Override
        public <U> CompletionStage<U> thenComposeAsync( Function<? super T, ? extends CompletionStage<U>> fn, Executor executor) {
            return new Own<>(inner.thenComposeAsync(fn, executor));
        }

        @Override
        public <U> CompletionStage<U> handle(BiFunction<? super T, Throwable, ? extends U> fn) {
            note("handle");
            return new Own<>(inner.handle(fn));
        }

        @Override
        public <U> CompletionStage<U> handleAsync(BiFunction<? super T, Throwable, ? extends U> fn) {
            note("handleAsync");
            return new Own<>(inner.handleAsync(fn));
        }

        @Override
        public <U> CompletionStage<U> handleAsync( BiFunction<? super T, Throwable, ? extends U> fn, Executor executor) {
            note("handleAsync on " + (executor == null ? "null" : "an executor"));
            return new Own<>(inner.handleAsync(fn, executor));
        }

        @Override
        public CompletionStage<T> whenComplete(BiConsumer<? super T, ? super Throwable> action) {
            return new Own<>(inner.whenComplete(action));
        }

        @Override
        public CompletionStage<T> whenCompleteAsync(BiConsumer<? super T, ? super Throwable> action) {
            return new Own<>(inner.whenCompleteAsync(action));
        }

        @Override
        public CompletionStage<T> whenCompleteAsync( BiConsumer<? super T, ? super Throwable> action, Executor executor) {
            return new Own<>(inner.whenCompleteAsync(action, executor));
        }

        @Override
        public CompletionStage<T> exceptionally(Function<Throwable, ? extends T> fn) {
            return new Own<>(inner.exceptionally(fn));
        }

        private static void note(String call) {
            if (trace) {
                System.out.print("{" + call + "} ");
            }
        }

        @Override
        public CompletableFuture<T> toCompletableFuture() {
            return inner.toCompletableFuture();
        }
    }

    static String describe(Throwable thrown) {
        Throwable cause = thrown.getCause();
        return thrown.getClass().getSimpleName()
                + (cause == null ? " " + thrown.getMessage() : " of " + cause.getMessage());
    }

    static void print(String name, CompletionStage<String> stage) {
        try {
            System.out.println(name + ": " + stage.toCompletableFuture().join());
        } catch (RuntimeException e) {
            System.out.println(name + " threw " + describe(e));
        }
    }

    static void all(String name, CompletionStage<String> source) {
        int[] executed = new int[1];
        Executor direct = task -> {
            executed[0]++;
            task.run();
        };
        print(name + " async", source.exceptionallyAsync(t -> "recovered " + describe(t)));
        print(name + " async on", source.exceptionallyAsync(t -> "recovered " + describe(t), direct));
        print(name + " compose", source.exceptionallyCompose(
                t -> CompletableFuture.completedFuture("composed " + describe(t))));
        print(name + " compose async", source.exceptionallyComposeAsync(
                t -> CompletableFuture.completedFuture("composed " + describe(t))));
        print(name + " compose async on", source.exceptionallyComposeAsync(
                t -> CompletableFuture.completedFuture("composed " + describe(t)), direct));
        print(name + " failing", source.exceptionallyAsync(t -> {
            throw new IllegalStateException("again");
        }));
        System.out.println(name + " executor ran some " + (executed[0] > 0));
    }

    public static void main(String[] args) {
        all("value", new Own<>(CompletableFuture.completedFuture("value")));
        CompletableFuture<String> failed = CompletableFuture.failedFuture(new IllegalStateException("broke"));
        all("failed", new Own<>(failed));
        all("dependent", new Own<>(failed.thenApply(v -> v)));
        CompletableFuture<String> later = new CompletableFuture<>();
        CompletionStage<String> recovered = new Own<>(later).exceptionallyAsync(t -> "later " + describe(t));
        later.completeExceptionally(new IllegalStateException("in time"));
        print("later", recovered);
        calls("calls, value", CompletableFuture.completedFuture("value"));
        calls("calls, failed", failed);
        calls("calls, not yet", new CompletableFuture<>());
    }

    /** Which of the stage's methods recovering calls, also for arguments nothing has looked at yet. */
    static void calls(String name, CompletableFuture<String> source) {
        Own<String> own = new Own<>(source);
        Function<Throwable, String> recover = t -> "recovered " + describe(t);
        Executor direct = Runnable::run;
        for (int form = 0; form < 4; form++) {
            System.out.print(name + " " + form + ": ");
            Own.trace = true;
            CompletionStage<String> result = switch (form) {
                case 0 -> own.exceptionallyAsync(recover);
                case 1 -> own.exceptionallyAsync(recover, direct);
                case 2 -> own.exceptionallyAsync(null);
                default -> own.exceptionallyAsync(recover, null);
            };
            CompletableFuture<String> future = result.toCompletableFuture();
            if (source.isDone()) {
                future.handle((v, t) -> v).join();
            }
            Own.trace = false;
            System.out.println(!future.isDone() ? "pending" : future.isCompletedExceptionally() ? "failed" : future.join());
        }    }
}
