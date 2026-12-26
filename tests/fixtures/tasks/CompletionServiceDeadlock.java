import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * A completion service that nothing can complete: the program's only threads wait, one in
 * {@code take} and, with {@code pool}, the pool's thread in a task that waits for a latch nobody
 * opens. The JVM waits for good.
 */
public class CompletionServiceDeadlock {
    public static void main(String[] args) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(1);
        ExecutorCompletionService<String> service = new ExecutorCompletionService<>(pool);
        CountDownLatch never = new CountDownLatch(1);
        service.submit(() -> {
            never.await();
            return "never";
        });
        System.out.println("waiting");
        service.take();
    }
}
