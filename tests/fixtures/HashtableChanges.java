import java.util.*;

/**
 * Random operations on a Hashtable and a Properties whose keys' hashCode and equals change the
 * table, which grows, during them. OpenJDK can lose or double a key then, so the check is not
 * against its table: each key the table holds is found, none is held twice, and size() counts them.
 */
public class HashtableChanges {
    static Random random = new Random(1);
    static Hashtable<Object, Object> table;
    static int depth;
    static boolean quiet;
    static int operations;
    static int changes;
    static int largest;

    static final class K {
        final int id;

        K(int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            change();
            return id % 5;
        }

        @Override
        public boolean equals(Object other) {
            change();
            return other instanceof K k && k.id == id;
        }
    }

    static void change() {
        if (quiet || depth >= 2 || random.nextInt(12) != 0) {
            return;
        }
        depth++;
        changes++;
        try {
            for (int n = random.nextInt(random.nextInt(10) == 0 ? 30 : 3); n >= 0; n--) {
                step();
            }
        } finally {
            depth--;
        }
    }

    static void step() {
        operations++;
        K key = new K(random.nextInt(60));
        try {
            switch (random.nextInt(operations / 2000 % 2 == 0 ? 10 : 14)) {
                case 0 -> table.put(key, "a");
                case 1 -> table.putIfAbsent(key, "b");
                case 2 -> table.computeIfAbsent(key, k -> "c");
                case 3 -> table.compute(key, (k, v) -> v == null ? "d" : null);
                case 4 -> table.merge(key, "e", (a, b) -> "f");
                case 5 -> table.get(key);
                case 6 -> table.replace(key, "g");
                case 7 -> table.computeIfPresent(key, (k, v) -> "h");
                case 8 -> table.containsKey(key);
                case 9 -> {
                    if (random.nextInt(20) == 0) {
                        table.clear();
                    }
                }
                case 10 -> table.remove(key);
                case 11 -> table.remove(key, "a");
                case 12 -> table.keySet().remove(key);
                default -> table.entrySet().remove(Map.entry(key, "a"));
            }
        } catch (ConcurrentModificationException e) {
            // A function, or equals() on every walk, changed the table.
        }
    }

    static void check() {
        quiet = true;
        Set<Integer> ids = new HashSet<>();
        for (Object key : table.keySet()) {
            if (!ids.add(((K) key).id)) {
                throw new AssertionError("held twice: " + ((K) key).id + " after " + operations);
            }
            if (!table.containsKey(key) || table.get(new K(((K) key).id)) == null) {
                throw new AssertionError("not found: " + ((K) key).id + " after " + operations);
            }
        }
        if (ids.size() != table.size()) {
            throw new AssertionError("size " + table.size() + ", walked " + ids.size() + " after " + operations);
        }
        largest = Math.max(largest, ids.size());
        quiet = false;
    }

    // equals() empties the table and puts the key back while a call that removes is looking for it.
    static void clearedUnderRemoval() {
        for (int call = 0; call < 4; call++) {
            Hashtable<Object, Object> map = new Hashtable<>();
            boolean[] armed = new boolean[1];
            Object key = new Object() {
                @Override
                public int hashCode() {
                    return 1;
                }

                @Override
                public boolean equals(Object other) {
                    if (armed[0]) {
                        armed[0] = false;
                        map.clear();
                        map.put(this, "again");
                    }
                    return other != null && other.getClass() == getClass();
                }
            };
            map.put(key, "v");
            armed[0] = true;
            switch (call) {
                case 0 -> map.entrySet().remove(Map.entry(key, "v"));
                case 1 -> map.remove(key);
                case 2 -> map.remove(key, "v");
                default -> map.keySet().remove(key);
            }
            int walked = 0;
            for (Object ignored : map.keySet()) {
                walked++;
            }
            if (map.size() != walked || map.containsKey(key) != (walked == 1)) {
                throw new AssertionError("call " + call + ": size " + map.size() + ", walked " + walked);
            }
        }
    }

    public static void main(String[] args) {
        clearedUnderRemoval();
        for (int round = 0; round < 200; round++) {
            table = round % 2 == 0 ? new Hashtable<>(1) : new Properties();
            for (int i = 0; i < 300; i++) {
                step();
                check();
            }
        }
        System.out.println("consistent, over 30 keys held: " + (largest > 30) + ", changed from inside: " + (changes > 1000));
    }
}
