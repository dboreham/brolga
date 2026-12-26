import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;

// A Treiber stack and a counter that several virtual threads use. Each thread yields between
// its read and its compare-and-set, so the others get in between and some sets fail.
public class VarHandleThreads {
    private static final class Node {
        final int value;
        Node next;

        Node(int value) {
            this.value = value;
        }
    }

    private static final class Stack {
        private static final VarHandle HEAD;

        static {
            try {
                HEAD = MethodHandles.lookup().findVarHandle(Stack.class, "head", Node.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        private volatile Node head;

        void push(int value) {
            Node node = new Node(value);
            Node seen;
            do {
                seen = (Node) HEAD.getVolatile(this);
                node.next = seen;
                Thread.yield();
            } while (!HEAD.compareAndSet(this, seen, node));
        }

        Node pop() {
            Node seen;
            do {
                seen = (Node) HEAD.getAcquire(this);
                if (seen == null) {
                    return null;
                }
                Thread.yield();
            } while (!HEAD.weakCompareAndSet(this, seen, seen.next));
            return seen;
        }
    }

    private static final VarHandle ADDED;
    private static final VarHandle SWAPPED;

    static {
        try {
            ADDED = MethodHandles.lookup().findStaticVarHandle(VarHandleThreads.class, "added", long.class);
            SWAPPED = MethodHandles.lookup().findStaticVarHandle(VarHandleThreads.class, "swapped", int.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private static volatile long added;
    private static volatile int swapped;

    public static void main(String[] args) throws InterruptedException {
        Stack stack = new Stack();
        long[] popped = {0};
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int first = t * 1000;
            threads.add(Thread.ofVirtual().start(() -> {
                for (int i = 0; i < 100; i++) {
                    stack.push(first + i);
                    ADDED.getAndAdd(1L);
                    int seen;
                    do {
                        seen = (int) SWAPPED.getOpaque();
                        Thread.yield();
                    } while ((int) SWAPPED.compareAndExchange(seen, seen + 1) != seen);
                    if (i % 2 == 1) {
                        // The pop yields, so the sum is read after it.
                        int value = stack.pop().value;
                        popped[0] += value;
                    }
                }
            }));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        long left = 0;
        int count = 0;
        for (Node node = stack.pop(); node != null; node = stack.pop()) {
            left += node.value;
            count++;
        }
        System.out.println(count + " " + (left + popped[0]) + " " + added + " " + swapped);
    }
}
