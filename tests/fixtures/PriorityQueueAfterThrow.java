import java.util.*;
import java.util.function.Supplier;

/**
 * What a PriorityQueue holds after its comparator threw, what remove() takes after next() did, and
 * what forEach() passes on when its action changes the queue.
 */
public class PriorityQueueAfterThrow {
    /** The comparison that throws, counted down from the arming of the comparator. */
    static int left = Integer.MAX_VALUE;

    static void show(String name, Supplier<Object> body) {
        try {
            System.out.println(name + ": " + body.get());
        } catch (RuntimeException e) {
            System.out.println(name + ": " + e.getClass().getSimpleName());
        }
    }

    static PriorityQueue<Integer> queue() {
        left = Integer.MAX_VALUE;
        PriorityQueue<Integer> q = new PriorityQueue<>((a, b) -> {
            if (--left == 0) {
                throw new IllegalStateException("compare");
            }
            return Integer.compare(a, b);
        });
        for (int x : new int[] {1, 5, 2, 8, 9, 3, 4, 10, 11, 12, 13, 14}) {
            q.add(x);
        }
        return q;
    }

    static void throwingComparator() {
        for (int at = 1; at <= 8; at++) {
            PriorityQueue<Integer> q = queue();
            left = at;
            show("poll " + at, q::poll);
            show("  holds", () -> q + " " + q.size());
            left = at;
            show("offer " + at, () -> q.offer(0));
            show("  holds", () -> q + " " + q.size());
        }
        for (int at = 1; at <= 6; at++) {
            for (int steps = 1; steps <= 5; steps++) {
                PriorityQueue<Integer> q = queue();
                Iterator<Integer> it = q.iterator();
                for (int i = 0; i < steps; i++) {
                    it.next();
                }
                left = at;
                show("iterator remove " + steps + " at " + at, () -> {
                    it.remove();
                    return "done";
                });
                left = Integer.MAX_VALUE;
                show("  holds", () -> q + " " + q.size());
                show("  next", it::next);
            }
        }
    }

    // Removing 16 moves the last element behind the iterator, which then gives it last.
    static void removeAfterExhaustion() {
        for (String kind : new String[] {"from the heap", "moved"}) {
            PriorityQueue<Integer> q = new PriorityQueue<>(List.of(3, 14, 10, 16, 14, 15, 11));
            Iterator<Integer> it = q.iterator();
            while (it.hasNext()) {
                int got = it.next();
                System.out.println("got " + got);
                if (kind.equals("moved") && got == 16) {
                    it.remove();
                }
            }
            show(kind + " next", it::next);
            show(kind + " remove", () -> {
                it.remove();
                return q;
            });
            show(kind + " remove again", () -> {
                it.remove();
                return q;
            });
        }
    }

    static PriorityQueue<Integer> numbers(int capacity) {
        PriorityQueue<Integer> q = new PriorityQueue<>(capacity);
        Collections.addAll(q, 9, 4, 7, 1, 8, 2, 6, 3, 5);
        return q;
    }

    // Every call is made, from the array the traversal started with, and a change is reported last.
    static void traversals() {
        String[] changes = {"none", "offer", "offer many", "poll", "remove", "remove missing", "clear", "removeIf nothing",
            "removeIf even", "throw"};
        // A full array, which the first offer replaces, and one with room to spare.
        for (int capacity : new int[] {9, 64}) {
            for (String change : changes) {
                for (int at : new int[] {0, 4, 8}) {
                    PriorityQueue<Integer> q = numbers(capacity);
                    List<Integer> given = new ArrayList<>();
                    String outcome = "ok";
                    try {
                        q.forEach(x -> {
                            given.add(x);
                            if (given.size() != at + 1) {
                                return;
                            }
                            switch (change) {
                                case "offer" -> q.offer(0);
                                case "offer many" -> {
                                    for (int i = 0; i < 70; i++) {
                                        q.offer(-i);
                                    }
                                }
                                case "poll" -> q.poll();
                                case "remove" -> q.remove(9);
                                case "remove missing" -> q.remove(100);
                                case "clear" -> q.clear();
                                case "removeIf nothing" -> q.removeIf(e -> false);
                                case "removeIf even" -> q.removeIf(e -> e % 2 == 0);
                                case "throw" -> throw new IllegalStateException();
                                default -> {
                                }
                            }
                        });
                    } catch (RuntimeException e) {
                        outcome = e.getClass().getSimpleName();
                    }
                    System.out.println(capacity + " " + change + " at " + at + ": " + outcome + " " + given + " "
                            + q.size() + " " + q.peek());
                }
            }
        }
        show("forEach null", () -> {
            new PriorityQueue<Integer>().forEach(null);
            return "ok";
        });
        show("iterator after forEach", () -> {
            PriorityQueue<Integer> q = numbers(9);
            Iterator<Integer> it = q.iterator();
            q.forEach(x -> {
            });
            return it.next();
        });
    }

    static final class Watched extends PriorityQueue<Integer> {
        @Override
        public Iterator<Integer> iterator() {
            System.out.print("iterator() ");
            return super.iterator();
        }

        @Override
        public int size() {
            System.out.print("size() ");
            return super.size();
        }
    }

    // The array forms copy the queue's own array and ask neither of the methods above.
    static void arrayCopies() {
        Watched q = new Watched();
        for (int x : new int[] {5, 3, 8, 1}) {
            q.add(x);
        }
        System.out.println(Arrays.toString(q.toArray()));
        System.out.println(Arrays.toString(q.toArray(new Integer[0])));
        Number[] room = {9, 9, 9, 9, 9, 9};
        System.out.println((q.toArray(room) == room) + " " + Arrays.toString(room));
        Object[] copy = q.toArray();
        copy[0] = 100;
        System.out.println(q.peek() + " " + copy.getClass().getSimpleName());
        show("toArray of another type", () -> q.toArray(new String[0]));
        show("toArray of null", () -> q.toArray((Integer[]) null));
        System.out.println(Arrays.toString(new PriorityQueue<String>().toArray()));
    }

    public static void main(String[] args) {
        arrayCopies();
        traversals();
        throwingComparator();
        removeAfterExhaustion();
    }
}
