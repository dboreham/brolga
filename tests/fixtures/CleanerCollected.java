import java.lang.ref.Cleaner;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Actions that the cleaner's thread runs once their objects are dropped. Each step waits for its
 * action, so the output does not depend on when a collection runs.
 */
public class CleanerCollected {
    static final Object KEPT = new Object();
    static Thread made;

    static void dropped(Cleaner cleaner, Runnable action) {
        cleaner.register(new Object(), action);
    }

    /** Collects until the latch opens: an object may be registered after a collection. */
    static void await(CountDownLatch done) throws InterruptedException {
        do {
            System.gc();
        } while (!done.await(10, TimeUnit.MILLISECONDS));
    }

    static void step(Cleaner cleaner, String label, Runnable action) throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        dropped(cleaner, () -> {
            System.out.println(label);
            try {
                action.run();
            } finally {
                done.countDown();
            }
        });
        await(done);
    }

    public static void main(String[] args) throws InterruptedException {
        Thread.setDefaultUncaughtExceptionHandler((thread, thrown) -> System.out.println("uncaught " + thrown));
        Cleaner cleaner = Cleaner.create();
        step(cleaner, "throws an exception", () -> {
            throw new IllegalStateException();
        });
        step(cleaner, "throws an error", () -> {
            throw new OutOfMemoryError("not really");
        });
        step(cleaner, "interrupts its thread", () -> Thread.currentThread().interrupt());
        step(cleaner, "allocates", () -> {
            for (int i = 0; i < 100; i++) {
                new StringBuilder("garbage").append(i).toString();
            }
            System.gc();
        });
        step(cleaner, "sleeps", () -> {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                System.out.println("interrupted");
            }
        });

        CountDownLatch nested = new CountDownLatch(1);
        step(cleaner, "registers another", () -> dropped(cleaner, () -> {
            System.out.println("the other");
            nested.countDown();
        }));
        await(nested);

        CountDownLatch started = new CountDownLatch(1);
        step(cleaner, "starts a thread", () -> new Thread(() -> {
            System.out.println("the thread");
            started.countDown();
        }).start());
        started.await();

        CountDownLatch twice = new CountDownLatch(2);
        Runnable count = twice::countDown;
        registerTwice(cleaner, count);
        await(twice);
        System.out.println("both actions of one object ran");

        explicitThenDropped(cleaner);
        step(cleaner, "after an action that had run", () -> { });

        many(cleaner);
        keptByItsAction(cleaner);
        actionHeldByItsCleanable(cleaner);
        dropsTheCleaner();
    }

    static void registerTwice(Cleaner cleaner, Runnable count) {
        Object object = new Object();
        cleaner.register(object, count);
        cleaner.register(object, count);
    }

    static void explicitThenDropped(Cleaner cleaner) {
        cleaner.register(new Object(), () -> System.out.println("cleaned once")).clean();
    }

    static void many(Cleaner cleaner) throws InterruptedException {
        int[] ran = new int[1];
        CountDownLatch done = new CountDownLatch(2000);
        for (int i = 0; i < 2000; i++) {
            Cleaner.Cleanable cleanable = cleaner.register(new int[100], () -> {
                ran[0]++;
                done.countDown();
            });
            if (i % 3 == 0) {
                cleanable.clean();
            }
        }
        await(done);
        Thread.sleep(20);
        System.out.println("actions run " + ran[0]);
    }

    /** An action that refers to its object keeps it, until it is cleaned by a call. */
    static void keptByItsAction(Cleaner cleaner) throws InterruptedException {
        Cleaner.Cleanable own = registerOwn(cleaner);
        step(cleaner, "a later object goes", () -> { });
        own.clean();
    }

    static Cleaner.Cleanable registerOwn(Cleaner cleaner) {
        StringBuilder object = new StringBuilder("itself");
        return cleaner.register(object, () -> System.out.println("action holding " + object));
    }

    static WeakReference<Runnable> weakly;

    /** A {@code Cleanable} still holds its action after a call has run it. */
    static void actionHeldByItsCleanable(Cleaner cleaner) throws InterruptedException {
        Cleaner.Cleanable ran = registerWatched(cleaner);
        ran.clean();
        for (int i = 0; i < 5; i++) {
            System.gc();
            Thread.sleep(1);
        }
        System.out.println("action collected " + weakly.refersTo(null));
        Reference.reachabilityFence(ran);
    }

    static Cleaner.Cleanable registerWatched(Cleaner cleaner) {
        int[] count = new int[1];
        Runnable action = () -> count[0]++;
        weakly = new WeakReference<>(action);
        return cleaner.register(KEPT, action);
    }

    /** The thread outlives a dropped cleaner while an action waits, and ends after the last. */
    static void dropsTheCleaner() throws InterruptedException {
        CountDownLatch done = new CountDownLatch(1);
        Object[] held = {new Object()};
        registerOnNew(held[0], () -> {
            System.out.println("action of a dropped cleaner");
            done.countDown();
        });
        System.gc();
        Thread.sleep(20);
        System.out.println("thread alive while an object is held " + made.isAlive());
        held[0] = null;
        await(done);
        for (int i = 0; i < 500 && made.isAlive(); i++) {
            System.gc();
            made.join(10);
        }
        System.out.println("thread alive after " + made.isAlive());

        newCleaner();
        for (int i = 0; i < 500 && made.isAlive(); i++) {
            System.gc();
            made.join(10);
        }
        System.out.println("unused cleaner's thread alive " + made.isAlive());
    }

    static void registerOnNew(Object object, Runnable action) {
        newCleaner().register(object, action);
    }

    static Cleaner newCleaner() {
        return Cleaner.create(task -> made = new Thread(task));
    }
}
