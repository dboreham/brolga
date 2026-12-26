import java.util.concurrent.*;

/** What execute of a thread-per-task executor does when its factory misbehaves. */
public class ThreadPerTaskProbe {
    static void t(String label, ExecutorService e, Runnable task) {
        try {
            e.execute(task);
            System.out.println(label + ": accepted");
        } catch (Throwable x) {
            System.out.println(label + ": " + x.getClass().getSimpleName() + " " + x.getMessage());
        }
        System.out.println("  shutdown " + e.isShutdown() + " terminated " + e.isTerminated());
    }

    public static void main(String[] args) {
        ExecutorService[] box = new ExecutorService[1];
        Runnable r = () -> { };
        ThreadFactory none = x -> {
            System.out.println("  factory");
            return null;
        };
        box[0] = Executors.newThreadPerTaskExecutor(none);
        t("null task", box[0], null);
        t("no thread", box[0], r);
        box[0].shutdown();
        t("shut down", box[0], r);
        t("shut down, null", box[0], null);
        box[0] = Executors.newThreadPerTaskExecutor(x -> {
            box[0].shutdown();
            return null;
        });
        t("factory shuts down, none", box[0], r);
        box[0] = Executors.newThreadPerTaskExecutor(x -> {
            box[0].shutdown();
            return new Thread(x);
        });
        t("factory shuts down", box[0], r);
        box[0] = Executors.newThreadPerTaskExecutor(x -> {
            Thread th = new Thread(x);
            th.start();
            return th;
        });
        t("started by the factory", box[0], r);
        box[0] = Executors.newThreadPerTaskExecutor(x -> {
            throw new Error("factory");
        });
        t("factory throws", box[0], r);
        box[0].shutdown();
        System.out.println("terminated " + box[0].isTerminated());
    }
}
