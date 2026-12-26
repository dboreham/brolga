import java.util.concurrent.TimeUnit;

/**
 * The orders PoolTakeProbe leaves open: a shut-down pool's last thread after a wait that gave
 * nothing, and an isEmpty that adds a thread while it answers. Uses PoolTakeProbe's queue.
 */
public class PoolTakeAgainProbe {
    public static void main(String[] args) {
        PoolTakeProbe.scenario("shut down inside a poll that answers null, a task still queued");
        PoolTakeProbe.pool(0, 1, 50);
        PoolTakeProbe.queue.waits.add(() -> {
            PoolTakeProbe.pool.shutdown();
            Thread.interrupted();
            return null;
        });
        PoolTakeProbe.pool.execute(PoolTakeProbe.task("a"));
        PoolTakeProbe.sleep(200);
        PoolTakeProbe.dump("later");
        PoolTakeProbe.finish();

        PoolTakeProbe.scenario("stopped inside a poll that answers null");
        PoolTakeProbe.pool(0, 1, 50);
        PoolTakeProbe.queue.waits.add(() -> {
            PoolTakeProbe.pool.shutdownNow();
            Thread.interrupted();
            return null;
        });
        PoolTakeProbe.pool.execute(PoolTakeProbe.task("a"));
        PoolTakeProbe.sleep(200);
        PoolTakeProbe.dump("later");
        PoolTakeProbe.finish();

        for (boolean answer : new boolean[] {true, false}) {
            PoolTakeProbe.scenario("isEmpty of a ran-out last thread adds a thread and answers " + answer);
            PoolTakeProbe.pool(0, 2, 50);
            PoolTakeProbe.queue.waits.add(() -> null);
            PoolTakeProbe.queue.empties.add(real -> {
                PoolTakeProbe.pool.setCorePoolSize(2);
                PoolTakeProbe.log("prestarted " + PoolTakeProbe.pool.prestartCoreThread());
                PoolTakeProbe.pool.setCorePoolSize(0);
                return answer;
            });
            PoolTakeProbe.pool.execute(PoolTakeProbe.task("a"));
            PoolTakeProbe.sleep(300);
            PoolTakeProbe.dump("later");
            PoolTakeProbe.finish();
        }

        PoolTakeProbe.scenario("take answers null at once for good; the main thread sleeps, then stops the pool");
        PoolTakeProbe.pool(1, 1, 50);
        for (int i = 0; i < 2_000_000; i++) {
            PoolTakeProbe.queue.waits.add(() -> null);
        }
        PoolTakeProbe.pool.prestartCoreThread();
        PoolTakeProbe.sleep(30);
        PoolTakeProbe.pool.shutdownNow();
        try {
            System.out.println("    terminated " + PoolTakeProbe.pool.awaitTermination(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            System.out.println("    interrupted");
        }
    }
}
