import java.util.*;

/**
 * Where a long bucket parts from OpenJDK 25 on purpose. It keeps the order of its chain, and no
 * compareTo of the program decides whether a key is there, so one that disagrees with equals or
 * throws loses and doubles nothing.
 */
public class MapSameHashDifferences {
    static int compares;

    /** equals goes by id, compareTo by a rank that equals does not read. */
    static final class Liar implements Comparable<Liar> {
        final int id;
        final int rank;

        Liar(int id, int rank) {
            this.id = id;
            this.rank = rank;
        }

        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Liar liar && liar.id == id;
        }

        @Override
        public int compareTo(Liar other) {
            compares++;
            return Integer.compare(rank, other.rank);
        }
    }

    record Thrower(int id) implements Comparable<Thrower> {
        @Override
        public int hashCode() {
            return 7;
        }

        @Override
        public int compareTo(Thrower other) {
            throw new IllegalStateException("compared");
        }
    }

    record Plain(int id) {
        @Override
        public int hashCode() {
            return 7;
        }
    }

    static String text(int i) {
        StringBuilder s = new StringBuilder();
        for (int b = 6; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    public static void main(String[] args) {
        for (int n : new int[] {4, 12, 100, 1000}) {
            Map<Liar, Integer> map = new HashMap<>();
            for (int i = 0; i < n; i++) {
                map.put(new Liar(i, i), i);
            }
            int found = 0;
            for (int i = 0; i < n; i++) {
                found += map.get(new Liar(i, n - i)) != null ? 1 : 0;
            }
            for (int i = 0; i < n; i++) {
                map.put(new Liar(i, n - i), -i);
            }
            System.out.println("lying " + n + ": found " + found + " size " + map.size());
        }
        Map<Thrower, Integer> throwers = new HashMap<>();
        for (int i = 0; i < 100; i++) {
            throwers.put(new Thrower(i), i);
        }
        System.out.println("throwing: " + throwers.get(new Thrower(50)) + " " + throwers.size());
        System.out.println("compareTo calls: " + compares);

        for (int n : new int[] {12, 100}) {
            Map<Object, Integer> strings = new HashMap<>(64);
            Map<Object, Integer> plain = new HashMap<>(64);
            for (int i = 0; i < n; i++) {
                strings.put(text(i), i);
                plain.put(new Plain(i), i);
            }
            System.out.println("strings " + n + ": " + strings.values());
            System.out.println("plain " + n + ": " + plain.values());
            for (int i = 0; i < n; i += 3) {
                strings.remove(text(i));
            }
            strings.computeIfAbsent(text(0), k -> 0);
            strings.put(text(3), 3);
            System.out.println("strings " + n + " changed: " + strings.values());
        }

        // Multiples of 64 share a bucket of 64. The table doubles with that bucket indexed, and
        // every other one of them stays while the rest move together.
        Map<Integer, Integer> split = new HashMap<>(64);
        for (int i = 0; i < 60; i++) {
            split.put(i * 37 % 60 * 64, i);
        }
        System.out.println("split: " + split.values());
        int found = 0;
        for (int i = 0; i < 60; i++) {
            found += split.get(i * 37 % 60 * 64) == i ? 1 : 0;
        }
        System.out.println("split found " + found);
    }
}
