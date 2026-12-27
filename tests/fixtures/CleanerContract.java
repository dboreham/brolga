import java.lang.ref.Cleaner;
import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/** What {@code Cleaner}'s calls do when nothing waits for the collector. */
public class CleanerContract {
    static final Object KEPT = new Object();

    interface Call {
        Object run() throws Exception;
    }

    static void show(String label, Call call) {
        try {
            System.out.println(label + ": " + call.run());
        } catch (Throwable thrown) {
            System.out.println(label + ": " + thrown.getClass().getName() + " " + thrown.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        Cleaner cleaner = Cleaner.create();
        arguments(cleaner);
        factories();
        cleaning(cleaner);
        cleanable(cleaner);
        defaultThread();
        twoThreads(cleaner);
    }

    static void arguments(Cleaner cleaner) {
        show("create(null)", () -> Cleaner.create(null));
        // The JVM's message here names its own code, so only the class is printed.
        try {
            Cleaner.create(task -> null);
        } catch (NullPointerException e) {
            System.out.println("no thread: NullPointerException");
        }
        show("register(null, action)", () -> cleaner.register(null, () -> { }));
        show("register(object, null)", () -> cleaner.register(KEPT, null));
        show("register(null, null)", () -> cleaner.register(null, null));
    }

    static void factories() throws InterruptedException {
        show("factory throws", () -> Cleaner.create(task -> {
            throw new UnsupportedOperationException("from the factory");
        }));
        Thread started = new Thread(() -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        });
        started.start();
        show("started thread", () -> Cleaner.create(task -> started));
        started.join();
        show("ended thread", () -> Cleaner.create(task -> started));
        System.out.println("ended thread is now a daemon " + started.isDaemon());

        Thread[] made = new Thread[1];
        Cleaner.create(task -> {
            made[0] = new Thread(task, "mine");
            made[0].setDaemon(false);
            return made[0];
        });
        System.out.println(made[0].getName() + " daemon " + made[0].isDaemon() + " alive " + made[0].isAlive()
                + " priority " + made[0].getPriority());

        ThreadFactory virtual = Thread.ofVirtual().factory();
        Cleaner onVirtual = Cleaner.create(virtual);
        CountDownLatch done = new CountDownLatch(1);
        onVirtual.register(KEPT, () -> {
            System.out.println("cleaned here, virtual " + Thread.currentThread().isVirtual());
            done.countDown();
        }).clean();
        done.await();
    }

    static void cleaning(Cleaner cleaner) {
        Cleaner.Cleanable once = cleaner.register(KEPT,
                () -> System.out.println("action on " + Thread.currentThread().getName()));
        once.clean();
        once.clean();

        Cleaner.Cleanable failing = cleaner.register(KEPT, () -> {
            throw new IllegalStateException("from the action");
        });
        show("clean, action throws", () -> {
            failing.clean();
            return "returned";
        });
        show("clean again", () -> {
            failing.clean();
            return "returned";
        });
        Cleaner.Cleanable error = cleaner.register(KEPT, () -> {
            throw new AssertionError("error from the action");
        });
        show("clean, action throws an error", () -> {
            error.clean();
            return "returned";
        });

        Cleaner.Cleanable[] self = new Cleaner.Cleanable[1];
        self[0] = cleaner.register(KEPT, () -> {
            System.out.println("cleans itself");
            self[0].clean();
        });
        self[0].clean();

        Cleaner.Cleanable first = cleaner.register(KEPT, () -> System.out.println("first of two"));
        Cleaner.Cleanable second = cleaner.register(KEPT, () -> System.out.println("second of two"));
        second.clean();
        first.clean();
    }

    @SuppressWarnings("unchecked")
    static void cleanable(Cleaner cleaner) {
        Cleaner.Cleanable cleanable = cleaner.register(KEPT, () -> System.out.println("still runs"));
        System.out.println("phantom " + (cleanable instanceof PhantomReference<?>));
        Reference<Object> reference = (Reference<Object>) cleanable;
        show("get", () -> reference.get());
        show("isEnqueued", () -> reference.isEnqueued());
        show("enqueue", () -> reference.enqueue());
        show("clear", () -> {
            reference.clear();
            return "returned";
        });
        show("refersTo", () -> reference.refersTo(KEPT));
        cleanable.clean();
        referent(cleaner);
    }

    /** A call's action finds its reference already referring to nothing, however it ends. */
    static void referent(Cleaner cleaner) {
        Cleaner.Cleanable[] made = new Cleaner.Cleanable[1];
        made[0] = cleaner.register(KEPT, () -> refers("during", made[0]));
        refers("before", made[0]);
        made[0].clean();
        refers("after", made[0]);
        made[0] = cleaner.register(KEPT, () -> {
            throw new IllegalStateException("from the action");
        });
        show("clean, to look after it", () -> {
            made[0].clean();
            return "returned";
        });
        refers("after a throw", made[0]);
    }

    @SuppressWarnings("unchecked")
    static void refers(String label, Cleaner.Cleanable cleanable) {
        Reference<Object> reference = (Reference<Object>) cleanable;
        System.out.println(label + ": the object " + reference.refersTo(KEPT) + ", nothing " + reference.refersTo(null));
    }

    static void defaultThread() throws InterruptedException {
        InheritableThreadLocal<String> local = new InheritableThreadLocal<>();
        local.set("of main");
        // The thread takes neither its creator's priority nor, below, its creator's daemon status.
        Thread.currentThread().setPriority(Thread.MIN_PRIORITY + 1);
        Cleaner cleaner = Cleaner.create();
        Thread.currentThread().setPriority(Thread.NORM_PRIORITY);
        CountDownLatch done = new CountDownLatch(1);
        dropped(cleaner, () -> {
            Thread thread = Thread.currentThread();
            System.out.println(thread.getName() + " daemon " + thread.isDaemon() + " priority "
                    + thread.getPriority() + " virtual " + thread.isVirtual() + " local " + local.get()
                    + " system loader " + (thread.getContextClassLoader() == ClassLoader.getSystemClassLoader()));
            done.countDown();
        });
        do {
            System.gc();
        } while (!done.await(10, TimeUnit.MILLISECONDS));
        System.out.println("next default name " + new Thread().getName());
    }

    static void dropped(Cleaner cleaner, Runnable action) {
        cleaner.register(new Object(), action);
    }

    static void twoThreads(Cleaner cleaner) throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch leave = new CountDownLatch(1);
        Cleaner.Cleanable slow = cleaner.register(KEPT, () -> {
            System.out.println("slow action begins");
            inside.countDown();
            try {
                leave.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            System.out.println("slow action ends");
        });
        Thread other = new Thread(slow::clean);
        other.start();
        inside.await();
        slow.clean();
        System.out.println("second clean returned");
        leave.countDown();
        other.join();
    }
}
