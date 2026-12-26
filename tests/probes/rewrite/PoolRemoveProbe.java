import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Whether a shut-down pool terminates when {@code remove} takes the last task out of its queue
 * while the only thread waits there. The queue hands nothing over, like one whose tasks are not
 * due yet.
 */
public class PoolRemoveProbe {
    @SuppressWarnings("serial")
    static final class Held extends LinkedBlockingQueue<Runnable> {
        @Override
        public Runnable take() throws InterruptedException {
            new CountDownLatch(1).await();
            return null;
        }
    }

    public static void main(String[] args) throws Exception {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new Held(), work -> {
            Thread thread = new Thread(work);
            thread.setDaemon(true);
            return thread;
        });
        pool.prestartCoreThread();
        Runnable task = () -> {};
        pool.getQueue().add(task);
        pool.shutdown();
        Thread.sleep(50);
        System.out.println("removed " + pool.remove(task));
        System.out.println("terminated " + pool.awaitTermination(2, TimeUnit.SECONDS));
    }
}
