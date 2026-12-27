import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;

// Virtual and platform threads that race on the same fields. Each gives way between a read and
// its compare-and-set, and inside an update function, so others get in between and sets fail.
public class FieldUpdaterThreads {
    static final class Node {
        final int value;
        Node next;

        Node(int value) {
            this.value = value;
        }
    }

    static final class Shared {
        volatile Node head;
        volatile int count;
        volatile int swaps;
        volatile long sum;
        volatile String log = "";
    }

    static final AtomicReferenceFieldUpdater<Shared, Node> HEAD =
            AtomicReferenceFieldUpdater.newUpdater(Shared.class, Node.class, "head");
    static final AtomicIntegerFieldUpdater<Shared> COUNT = AtomicIntegerFieldUpdater.newUpdater(Shared.class, "count");
    static final AtomicIntegerFieldUpdater<Shared> SWAPS = AtomicIntegerFieldUpdater.newUpdater(Shared.class, "swaps");
    static final AtomicLongFieldUpdater<Shared> SUM = AtomicLongFieldUpdater.newUpdater(Shared.class, "sum");
    static final AtomicReferenceFieldUpdater<Shared, String> LOG =
            AtomicReferenceFieldUpdater.newUpdater(Shared.class, String.class, "log");

    static void giveWay() {
        Thread.yield();
    }

    static void push(Shared shared, int value) {
        Node node = new Node(value);
        Node seen;
        do {
            seen = HEAD.get(shared);
            node.next = seen;
            giveWay();
        } while (!HEAD.compareAndSet(shared, seen, node));
    }

    static Node pop(Shared shared) {
        Node seen;
        do {
            seen = HEAD.get(shared);
            if (seen == null) {
                return null;
            }
            giveWay();
        } while (!HEAD.weakCompareAndSet(shared, seen, seen.next));
        return seen;
    }

    static void run(Thread.Builder builder) throws InterruptedException {
        Shared shared = new Shared();
        AtomicLong popped = new AtomicLong();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int first = t * 1000;
            threads.add(builder.start(() -> {
                for (int i = 0; i < 60; i++) {
                    push(shared, first + i);
                    COUNT.getAndIncrement(shared);
                    SUM.addAndGet(shared, i);
                    int seen;
                    do {
                        seen = SWAPS.get(shared);
                        giveWay();
                    } while (!SWAPS.compareAndSet(shared, seen, seen + 1));
                    SUM.getAndUpdate(shared, v -> {
                        giveWay();
                        return v + 1;
                    });
                    COUNT.accumulateAndGet(shared, 1, (a, b) -> {
                        giveWay();
                        return a + b;
                    });
                    if (i % 20 == 0) {
                        LOG.updateAndGet(shared, v -> {
                            giveWay();
                            return v + "x";
                        });
                    }
                    if (i % 2 == 1) {
                        popped.addAndGet(pop(shared).value);
                    }
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        long left = 0;
        int count = 0;
        for (Node node = pop(shared); node != null; node = pop(shared)) {
            left += node.value;
            count++;
        }
        System.out.println(count + " " + (left + popped.get()) + " " + shared.count + " " + shared.swaps + " "
                + shared.sum + " " + shared.log.length());
    }

    public static void main(String[] args) throws InterruptedException {
        // A hook makes program code poll for signals, so these run as a build with polls.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("hook")));
        run(Thread.ofVirtual());
        run(Thread.ofPlatform());
    }
}
