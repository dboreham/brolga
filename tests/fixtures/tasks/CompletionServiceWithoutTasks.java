import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * An {@code ExecutorCompletionService} on executors that run each task in the caller, in a program
 * that starts no thread: submitting, taking what is queued and polling stay in their one-thread
 * form, so it links none of the scheduler. With an argument it takes from a service with nothing
 * queued, for the deadlock report.
 */
public class CompletionServiceWithoutTasks {
    /** Runs each task as it is handed over. */
    static final class Inline extends AbstractExecutorService {
        @Override
        public void execute(Runnable command) {
            command.run();
        }

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return false;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0) {
            waitForGood();
        }
        for (CompletionService<String> service : List.of(new ExecutorCompletionService<String>(Runnable::run),
                new ExecutorCompletionService<String>(new Inline()))) {
            service.submit(() -> "one");
            service.submit(() -> {
                throw new IllegalStateException("two");
            });
            service.submit(() -> { }, "three");
            System.out.println(service.take().get());
            try {
                service.take().get();
            } catch (java.util.concurrent.ExecutionException e) {
                System.out.println(e.getCause().getMessage());
            }
            Future<String> last = service.poll(0, TimeUnit.SECONDS);
            System.out.println(last.get() + " " + service.poll() + " " + service.poll(0, TimeUnit.SECONDS));
        }
    }

    private static void waitForGood() throws InterruptedException {
        System.out.println("waiting");
        new ExecutorCompletionService<String>(Runnable::run).take();
    }
}
