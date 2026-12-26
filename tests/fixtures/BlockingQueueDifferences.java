import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Spliterator;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.SynchronousQueue;
import java.util.function.Supplier;

/**
 * Where OpenJDK 25 and this library differ on the blocking queues. Only the native side runs.
 *
 * <p>Most cases are code the queue calls that changes the queue: an element's equals, a
 * predicate, a consumer, a collection given as an argument. The API promises no outcome for
 * them. The JVM's queues let the callback in through a reentrant lock and then go on with what
 * they read before it, which leaves several of them broken (toString throws, or a walk does not
 * end); here a walk goes by element numbers, ends at the last element there was when it began,
 * and a removal looks its element up again, so each case prints one outcome and the queue stays
 * whole. The three kinds of queue give one outcome and it is printed once.
 *
 * <p>The others are choices the API leaves open: an ArrayBlockingQueue's iterator follows the
 * queue as the linked queues' do; removeIf, removeAll and retainAll on a full ArrayBlockingQueue
 * let waiting adders in; a SynchronousQueue that is not fair serves waiters in the order they
 * came; and an element added while a taker waits is that taker's from then on.
 */
public class BlockingQueueDifferences {
    static final int CAPACITY = 8;
    static final int LIMIT = 200;

    /** What an element's equals or toString does to the queue, and how many calls are left. */
    static Runnable hook;
    static int steps;

    static void step() {
        if (++steps > LIMIT) {
            throw new IllegalStateException("too many steps");
        }
        Runnable h = hook;
        if (h != null) {
            h.run();
        }
    }

    static final class K {
        final int id;
        final boolean loud;

        K(int id) {
            this(id, false);
        }

        K(int id, boolean loud) {
            this.id = id;
            this.loud = loud;
        }

        @Override
        public boolean equals(Object o) {
            step();
            return o instanceof K k && k.id == id;
        }

        @Override
        public int hashCode() {
            return id;
        }

        @Override
        public String toString() {
            if (loud) {
                step();
            }
            return "K" + id;
        }
    }

    interface Body {
        Object run() throws Exception;
    }

    static BlockingQueue<K> q;

    static void t(String name, Body body) {
        steps = 0;
        String result;
        try {
            result = String.valueOf(body.run());
        } catch (Throwable e) {
            result = e.getClass().getName() + (e instanceof IllegalStateException ? " " + e.getMessage() : "");
        } finally {
            hook = null;
        }
        String after;
        try {
            after = q + whole();
        } catch (Throwable e) {
            after = "(broken: " + e.getClass().getName() + ")";
        }
        outcomes.computeIfAbsent(name, key -> new ArrayList<>()).add(result + " " + after);
    }

    static final Map<String, List<String>> outcomes = new LinkedHashMap<>();

    /** Empty when the queue's views of itself agree. */
    static String whole() {
        int n = 0;
        for (Iterator<K> it = q.iterator(); it.hasNext(); it.next()) {
            if (++n > LIMIT) {
                return " (the iterator does not end)";
            }
        }
        Object[] a = q.toArray();
        if (n != q.size() || a.length != n || q.remainingCapacity() != CAPACITY - n
                || (n > 0 && a[0] != q.peek()) || (n == 0) != q.isEmpty()) {
            return " (not whole: " + n + " " + q.size() + " " + a.length + " " + q.remainingCapacity() + ")";
        }
        return "";
    }

    static Supplier<BlockingQueue<K>> maker;

    static void fill(int n) {
        hook = null;
        q = maker.get();
        for (int i = 0; i < n; i++) {
            q.add(new K(i));
        }
    }

    static void run(Supplier<BlockingQueue<K>> make) {
        maker = make;
        fill(4);
        t("contains what equals adds", () -> {
            hook = () -> q.offer(new K(60));
            return q.contains(new K(60));
        });
        fill(4);
        t("contains while equals takes the first", () -> {
            hook = () -> q.poll();
            return q.contains(new K(3));
        });
        fill(4);
        t("contains while equals clears", () -> {
            hook = () -> q.clear();
            return q.contains(new K(3));
        });
        fill(4);
        t("remove while equals takes the first", () -> {
            hook = () -> q.poll();
            return q.remove(new K(3));
        });
        fill(4);
        t("remove what equals takes", () -> {
            hook = () -> q.poll();
            return q.remove(new K(0));
        });
        fill(4);
        t("remove while equals clears", () -> {
            hook = () -> q.clear();
            return q.remove(new K(1));
        });
        fill(4);
        t("remove while equals clears and adds an equal", () -> {
            hook = () -> {
                if (steps == 2) {
                    q.clear();
                    q.add(new K(7));
                    q.add(new K(1));
                }
            };
            return q.remove(new K(1));
        });
        fill(4);
        t("removeIf while the predicate adds", () -> q.removeIf(k -> {
            step();
            q.offer(new K(k.id + 10));
            return k.id % 2 == 0;
        }));
        fill(4);
        t("removeIf while the predicate takes the first", () -> q.removeIf(k -> {
            step();
            q.poll();
            return k.id == 3;
        }));
        fill(4);
        t("removeIf while the predicate clears", () -> q.removeIf(k -> {
            step();
            q.clear();
            return true;
        }));
        fill(4);
        t("removeIf while the predicate removes what it accepts", () -> q.removeIf(k -> {
            step();
            q.remove(k);
            return true;
        }));
        fill(4);
        t("removeAll while contains adds", () -> q.removeAll(new AbstractList<K>() {
            @Override
            public boolean contains(Object o) {
                step();
                q.offer(new K(((K) o).id + 10));
                return ((K) o).id < 2;
            }

            @Override
            public K get(int i) {
                throw new IndexOutOfBoundsException();
            }

            @Override
            public int size() {
                return 0;
            }
        }));
        fill(4);
        t("retainAll while contains takes the first", () -> q.retainAll(new AbstractList<K>() {
            @Override
            public boolean contains(Object o) {
                step();
                q.poll();
                return ((K) o).id == 3;
            }

            @Override
            public K get(int i) {
                throw new IndexOutOfBoundsException();
            }

            @Override
            public int size() {
                return 0;
            }
        }));
        fill(4);
        t("forEach while the action clears", () -> {
            List<K> seen = new ArrayList<>();
            q.forEach(k -> {
                step();
                seen.add(k);
                q.clear();
            });
            return seen;
        });
        fill(4);
        t("drainTo while add takes the next", () -> {
            List<K> to = new ArrayList<>() {
                @Override
                public boolean add(K k) {
                    step();
                    q.poll();
                    return super.add(k);
                }
            };
            return q.drainTo(to) + " " + to;
        });
        fill(4);
        t("drainTo while add clears", () -> {
            List<K> to = new ArrayList<>() {
                @Override
                public boolean add(K k) {
                    step();
                    q.clear();
                    return super.add(k);
                }
            };
            return q.drainTo(to) + " " + to;
        });
        fill(CAPACITY);
        t("drainTo a full queue while add fills the room", () -> {
            List<K> to = new ArrayList<>() {
                @Override
                public boolean add(K k) {
                    step();
                    while (q.offer(new K(100 + steps))) {
                        step();
                    }
                    if (k.id == 2) {
                        throw new IllegalStateException("thrown");
                    }
                    return super.add(k);
                }
            };
            try {
                return q.drainTo(to);
            } catch (IllegalStateException e) {
                return e.getMessage() + " after " + to;
            }
        });
        fill(4);
        t("spliterator while the action removes", () -> {
            List<K> seen = new ArrayList<>();
            Spliterator<K> s = q.spliterator();
            s.forEachRemaining(k -> {
                step();
                seen.add(k);
                q.remove(new K(k.id + 1));
            });
            return seen;
        });
        if (!(make.get() instanceof BlockingDeque)) {
            return;
        }
        fill(4);
        t("removeLastOccurrence while equals takes the last", () -> {
            BlockingDeque<K> d = (BlockingDeque<K>) q;
            hook = () -> d.pollLast();
            return d.removeLastOccurrence(new K(0));
        });
    }

    static void iterators() {
        for (boolean array : new boolean[] {true, false}) {
            BlockingQueue<Integer> q = array ? new ArrayBlockingQueue<>(4) : new LinkedBlockingQueue<>(4);
            q.add(1);
            Iterator<Integer> it = q.iterator();
            q.add(2);
            List<Integer> seen = new ArrayList<>();
            it.forEachRemaining(seen::add);
            String removed;
            try {
                it.remove();
                removed = "removed";
            } catch (IllegalStateException e) {
                removed = e.getClass().getName();
            }
            System.out.println((array ? "array" : "linked") + " iterator made before an add, then remove: " + seen
                    + " " + removed + " " + q);
        }
        for (boolean array : new boolean[] {true, false}) {
            BlockingQueue<Integer> q = array ? new ArrayBlockingQueue<>(10) : new LinkedBlockingQueue<>(10);
            for (int i = 0; i < 10; i++) {
                q.add(i);
            }
            Spliterator<Integer> rest = q.spliterator();
            Spliterator<Integer> prefix = rest.trySplit();
            System.out.println((array ? "array" : "linked") + " split of ten: " + prefix.estimateSize() + " and "
                    + rest.estimateSize());
        }
    }

    static final long TURNS = 200_000_000L;

    interface Wait {
        String run() throws InterruptedException;
    }

    static final class Task {
        Thread thread;
        volatile String result;
    }

    static Task go(String name, Wait body) {
        Task task = new Task();
        task.thread = Thread.ofVirtual().name(name).start(() -> {
            try {
                task.result = body.run() + ", interrupt " + Thread.currentThread().isInterrupted();
            } catch (InterruptedException e) {
                task.result = "InterruptedException";
            }
        });
        return task;
    }

    static Task waiting(Task task) {
        for (long turn = 0;; turn++) {
            Thread.State state = task.thread.getState();
            if (state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING) {
                return task;
            }
            if (state == Thread.State.TERMINATED || turn > TURNS) {
                throw new IllegalStateException(task.thread.getName() + " does not wait: " + task.result);
            }
            Thread.yield();
        }
    }

    static String join(Task... tasks) throws InterruptedException {
        StringBuilder sb = new StringBuilder();
        for (Task task : tasks) {
            task.thread.join(60_000);
            if (task.thread.isAlive()) {
                throw new IllegalStateException(task.thread.getName() + " does not end");
            }
            sb.append(sb.length() == 0 ? "" : "; ").append(task.thread.getName()).append(' ').append(task.result);
        }
        return sb.toString();
    }

    static Task adder(BlockingQueue<String> q, String name) {
        return waiting(go(name, () -> {
            q.put(name);
            return "added";
        }));
    }

    /**
     * drainTo into collections that use the queue, or let a thread use it, while they add. The
     * JVM's drain holds the queue's lock across the collection's add, so its queue still counts
     * the element, a put by the collection waits for itself, and other threads wait for the end.
     */
    static void drains() throws InterruptedException {
        for (boolean array : new boolean[] {true, false}) {
            String kind = array ? "array" : "linked";
            BlockingQueue<String> q = array ? new ArrayBlockingQueue<>(1) : new LinkedBlockingQueue<>(1);
            q.add("A");
            List<String> to = new ArrayList<>() {
                @Override
                public boolean add(String s) {
                    try {
                        q.put(s + "2");
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                    return super.add(s + " size " + q.size() + " room " + q.remainingCapacity());
                }
            };
            System.out.println(kind + " drainTo of a full queue of one while add puts to it: " + q.drainTo(to) + " "
                    + to + " " + q);

            Task[] taker = new Task[1];
            for (boolean refuse : new boolean[] {false, true}) {
                q.clear();
                q.add("A");
                Task adder = adder(q, "B");
                List<String> joining = new ArrayList<>() {
                    @Override
                    public boolean add(String s) {
                        taker[0] = go("taker", q::take);
                        try {
                            join(taker[0]);
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                        if (refuse) {
                            throw new IllegalStateException("refused");
                        }
                        return super.add(s);
                    }
                };
                String drained;
                try {
                    drained = String.valueOf(q.drainTo(joining));
                } catch (IllegalStateException e) {
                    drained = e.getMessage();
                }
                System.out.println(kind + " drainTo of one while add waits for a taker"
                        + (refuse ? " and then throws: " : ": ") + drained + " " + joining + " " + join(adder) + "; taker "
                        + taker[0].result + " " + q);
            }
        }
    }

    /** Waiters on the queues that are not fair, each named with what it got. */
    static void arrivalOrder() throws InterruptedException {
        List<BlockingQueue<String>> queues = List.of(new ArrayBlockingQueue<>(2), new LinkedBlockingQueue<>(2),
                new LinkedBlockingDeque<>(2));
        for (BlockingQueue<String> q : queues) {
            String kind = q.getClass().getSimpleName();
            Task t0 = waiting(go("t0", q::take));
            Task t1 = waiting(go("t1", q::take));
            Task t2 = waiting(go("t2", q::take));
            q.put("A");
            q.put("B");
            q.put("C");
            System.out.println(kind + ", not fair, three takers: " + join(t0, t1, t2));
            q.addAll(List.of("X", "Y"));
            Task a = adder(q, "A");
            Task b = adder(q, "B");
            Task c = adder(q, "C");
            List<String> drained = new ArrayList<>();
            q.drainTo(drained);
            String afterDrain = join(a, b) + " " + q;
            drained.add(q.take());
            System.out.println(kind + ", not fair, three adders: " + afterDrain + " " + join(c) + " " + drained + " "
                    + q);
            q.clear();
        }
    }

    static void threads() throws InterruptedException {
        ArrayBlockingQueue<String> array = new ArrayBlockingQueue<>(2);
        array.addAll(List.of("X", "Y"));
        Task a = adder(array, "A");
        Task b = adder(array, "B");
        Task c = adder(array, "C");
        boolean removed = array.removeIf(s -> true);
        System.out.println("array removeIf with adders waiting: " + removed + " " + join(a, b) + " " + array);
        removed = array.retainAll(List.of("B"));
        System.out.println("array retainAll with an adder waiting: " + removed + " " + join(c) + " " + array);
        a = adder(array, "D");
        removed = array.removeAll(List.of("B", "C"));
        System.out.println("array removeAll with an adder waiting: " + removed + " " + join(a) + " " + array);

        SynchronousQueue<String> s = new SynchronousQueue<>();
        Task t0 = waiting(go("t0", s::take));
        Task t1 = waiting(go("t1", s::take));
        Task t2 = waiting(go("t2", s::take));
        s.put("A");
        s.put("B");
        s.put("C");
        System.out.println("synchronous queue, not fair, three takers: " + join(t0, t1, t2));
        a = adder(s, "D");
        b = adder(s, "E");
        c = adder(s, "F");
        List<String> drained = new ArrayList<>();
        s.drainTo(drained);
        System.out.println("synchronous queue, not fair, three adders: " + drained + " " + join(a, b, c));

        for (boolean fair : new boolean[] {false, true}) {
            ArrayBlockingQueue<String> q = new ArrayBlockingQueue<>(2, fair);
            t0 = waiting(go("t0", q::take));
            q.put("A");
            String polled = q.poll();
            System.out.println((fair ? "fair " : "") + "array put then poll with a taker waiting: " + polled + " "
                    + q.size() + " " + join(t0));

            t0 = waiting(go("t0", q::take));
            t1 = waiting(go("t1", q::take));
            t0.thread.interrupt();
            q.put("B");
            String first = join(t0);
            q.put("C");
            System.out.println((fair ? "fair " : "") + "array taker interrupted, then an element added: " + first
                    + "; " + join(t1) + " " + q);

            q.addAll(List.of("X", "Y"));
            a = adder(q, "A");
            b = adder(q, "B");
            a.thread.interrupt();
            String taken = q.take();
            first = join(a);
            taken += q.take();
            System.out.println((fair ? "fair " : "") + "array adder interrupted, then room made: " + taken + " "
                    + first + "; " + join(b) + " " + q);
        }
    }

    public static void main(String[] args) throws InterruptedException {
        run(() -> new ArrayBlockingQueue<>(CAPACITY));
        run(() -> new LinkedBlockingQueue<>(CAPACITY));
        run(() -> new LinkedBlockingDeque<>(CAPACITY));
        String[] kinds = {"array queue", "linked queue", "linked deque"};
        outcomes.forEach((name, results) -> {
            boolean one = results.stream().distinct().count() == 1;
            if (one && results.size() == kinds.length || results.size() == 1) {
                System.out.println(name + ": " + results.get(0));
            } else {
                for (int i = 0; i < results.size(); i++) {
                    System.out.println(name + ", " + kinds[i] + ": " + results.get(i));
                }
            }
        });
        iterators();
        drains();
        arrivalOrder();
        threads();
    }
}
