import java.util.concurrent.*;

// The parts of java.util.concurrent and the thread APIs that the notes name as missing.
public class ConcurrentAbsent {
    public static void main(String[] args) throws Exception {
        new ForkJoinPool();
        new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, null);
        Executors.newScheduledThreadPool(1);
        CompletableFuture.delayedExecutor(1, TimeUnit.SECONDS);
        new CountDownLatch(1);
        new Semaphore(1);
        new CyclicBarrier(1);
        new Phaser();
        new Exchanger<Object>();
        new LinkedBlockingQueue<Object>();
        new ConcurrentLinkedQueue<Object>();
        new CopyOnWriteArrayList<Object>();
        Thread.currentThread().getThreadGroup().getName();
        Thread.getAllStackTraces();
    }
}
