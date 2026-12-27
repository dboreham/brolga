import java.lang.ref.Cleaner;
import java.util.concurrent.CountDownLatch;

/**
 * A dropped cleaner's thread ends when a call completes the last action, also by a throw, and not
 * while any action still runs: the order the class documentation gives. The JVM ends the thread
 * only after a timed wait of its own, so this runs natively only.
 */
public class CleanerEnds {
    static final Object KEPT = new Object();
    static Thread made;

    static Cleaner newCleaner() {
        return Cleaner.create(task -> made = new Thread(task));
    }

    static Cleaner.Cleanable register(Runnable action) {
        return newCleaner().register(KEPT, action);
    }

    /** Lets the thread see that its cleaner has gone. */
    static void drop() throws InterruptedException {
        System.gc();
        Thread.sleep(20);
        System.out.println("waiting " + made.isAlive());
    }

    static void ended(String label) throws InterruptedException {
        made.join(5_000);
        System.out.println(label + " " + !made.isAlive());
    }

    static Runnable slow(CountDownLatch inside, CountDownLatch leave) {
        return () -> {
            inside.countDown();
            try {
                leave.await();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            System.out.println("slow action ends");
        };
    }

    /**
     * Ends a slow action in another thread's call. With {@code another}, the call that completes
     * meanwhile cleans the last registration that no call had taken.
     */
    static void during(boolean another) throws InterruptedException {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch leave = new CountDownLatch(1);
        Cleaner.Cleanable[] pair = registerPair(slow(inside, leave), another);
        drop();
        Thread other = new Thread(pair[0]::clean);
        other.start();
        inside.await();
        if (another) {
            pair[1].clean();
        }
        made.join(100);
        System.out.println("ended during the action " + !made.isAlive());
        leave.countDown();
        other.join();
        ended("ended after the action");
    }

    static Cleaner.Cleanable[] registerPair(Runnable first, boolean another) {
        Cleaner cleaner = newCleaner();
        return new Cleaner.Cleanable[] {
            cleaner.register(KEPT, first),
            another ? cleaner.register(KEPT, () -> System.out.println("another cleaned")) : null,
        };
    }

    public static void main(String[] args) throws InterruptedException {
        Cleaner.Cleanable last = register(() -> System.out.println("cleaned"));
        drop();
        last.clean();
        ended("ended");

        Cleaner.Cleanable failing = register(() -> {
            throw new IllegalStateException("from the action");
        });
        drop();
        try {
            failing.clean();
        } catch (IllegalStateException e) {
            System.out.println("clean threw " + e.getMessage());
        }
        ended("ended after the throw");

        during(false);
        during(true);
    }
}
