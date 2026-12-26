package java.util.concurrent;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/** An executor that starts a new thread from its factory for every task. */
final class ThreadPerTaskExecutor extends TerminatingExecutorService {
    private final ThreadFactory factory;
    /** The tasks started and not ended. Never keyed by the program's thread. */
    private final LinkedHashSet<Task> running = new LinkedHashSet<>();
    private boolean shutdown;

    private final class Task implements Runnable {
        private final Runnable task;
        private Thread thread;

        Task(Runnable task) {
            this.task = task;
        }

        @Override
        public void run() {
            try {
                task.run();
            } finally {
                running.remove(this);
                terminationChanged();
            }
        }
    }

    ThreadPerTaskExecutor(ThreadFactory factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    @Override
    public void execute(Runnable task) {
        Objects.requireNonNull(task);
        refuseAfterShutdown();
        Task counted = new Task(task);
        Thread thread = factory.newThread(counted);
        if (thread == null) {
            throw new RejectedExecutionException();
        }
        // The factory is the program's and may have shut this executor down.
        refuseAfterShutdown();
        counted.thread = thread;
        // Counted from before the start: the thread may run, and end, inside it.
        running.add(counted);
        try {
            thread.start();
        } catch (Throwable thrown) {
            running.remove(counted);
            terminationChanged();
            throw thrown;
        }
    }

    private void refuseAfterShutdown() {
        if (shutdown) {
            throw new RejectedExecutionException();
        }
    }

    @Override
    public void shutdown() {
        shutdown = true;
        terminationChanged();
    }

    @Override
    public List<Runnable> shutdownNow() {
        shutdown = true;
        // A copy, since a subclass's interrupt may switch to a thread that changes the set.
        for (Task task : new ArrayList<>(running)) {
            task.thread.interrupt();
        }
        terminationChanged();
        return new ArrayList<>();
    }

    @Override
    public boolean isShutdown() {
        return shutdown;
    }

    @Override
    public boolean isTerminated() {
        return shutdown && running.isEmpty();
    }
}
