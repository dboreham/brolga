import java.util.*;

/**
 * Random operations on a PriorityQueue and its iterator, and on the bulk edits of ArrayList and
 * Vector, from a fixed seed. Each line hashes what the program could see over a block of rounds, so
 * a difference names the block.
 */
public class ListQueueRandomRounds {
    static final int BLOCK = 20;
    static int hash;
    static int seed = 12345;

    static int random(int bound) {
        seed = seed * 1103515245 + 12345;
        return (seed >>> 8) % bound;
    }

    static void note(Object o) {
        hash = hash * 31 + String.valueOf(o).hashCode();
    }

    static void report(String name, int round) {
        if (round % BLOCK == BLOCK - 1) {
            System.out.println(name + " " + (round - BLOCK + 1) + ".." + round + " " + hash);
            hash = 0;
        }
    }

    static PriorityQueue<Integer> queue(int size, List<String> calls) {
        PriorityQueue<Integer> q = new PriorityQueue<>((a, b) -> {
            calls.add(a + "?" + b);
            return Integer.compare(a, b);
        });
        for (int i = 0; i < size; i++) {
            q.add(random(20));
        }
        return q;
    }

    static void iterators(int rounds) {
        for (int round = 0; round < rounds; round++) {
            List<String> calls = new ArrayList<>();
            PriorityQueue<Integer> q = queue(random(14), calls);
            Iterator<Integer> it = q.iterator();
            for (int step = 0; step < 40; step++) {
                try {
                    switch (random(8)) {
                        case 0, 1, 2 -> note(it.next());
                        case 3, 4, 5 -> it.remove();
                        case 6 -> note(it.hasNext());
                        default -> {
                            if (random(6) == 0) {
                                q.add(random(20));
                            }
                        }
                    }
                } catch (RuntimeException e) {
                    note(e.getClass().getSimpleName());
                }
                note(q);
            }
            note(calls);
            report("iterators", round);
        }
    }

    static void removals(int rounds) {
        for (int round = 0; round < rounds; round++) {
            List<String> calls = new ArrayList<>();
            PriorityQueue<Integer> q = queue(random(24), calls);
            int divisor = 1 + random(6);
            note(q.removeIf(x -> {
                calls.add("test " + x);
                return x % divisor == 0;
            }));
            note(q);
            List<Integer> source = new ArrayList<>();
            for (int i = random(24); i > 0; i--) {
                source.add(random(20));
            }
            for (List<Integer> list : List.of(new ArrayList<>(source), new Vector<>(source))) {
                note(list.removeIf(x -> {
                    calls.add("test " + x);
                    return x % divisor == 0;
                }));
                note(list);
                note(list.size());
                int at = random(list.size() + 1);
                note(list.addAll(at, source.subList(0, random(source.size() + 1))));
                list.add(random(list.size() + 1), 99);
                note(list);
            }
            note(new PriorityQueue<>(q));
            note(new PriorityQueue<>((Collection<Integer>) q));
            note(calls);
            report("removals", round);
        }
    }

    public static void main(String[] args) {
        iterators(200);
        removals(100);
    }
}
