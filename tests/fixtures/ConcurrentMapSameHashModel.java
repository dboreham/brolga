import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Random operations on ConcurrentHashMaps whose keys have few hash codes, with functions that
 * change the map and throw, each compared with a list of pairs. OpenJDK forbids such functions, so
 * the list is the reference here and not the JVM's map.
 */
public class ConcurrentMapSameHashModel {
    static Random random;
    static int operations;
    static int longest;

    // "Aa" and "BB" have the same hash code, so all strings of one length built from them do too.
    static String text(int i, int blocks) {
        StringBuilder s = new StringBuilder();
        for (int b = blocks - 1; b >= 0; b--) {
            s.append((i >> b & 1) == 0 ? "Aa" : "BB");
        }
        return s.toString();
    }

    static final int[] HASHES = {
        text(0, 8).hashCode(), text(0, 9).hashCode(), 0, 1 << 16 | 1, 2 << 16 | 2, 64, 128
    };

    record Plain(int id, int hash) {
        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** Equals a string of its text, though no string equals it. */
    record Alias(String text) {
        @Override
        public int hashCode() {
            return text.hashCode();
        }

        @Override
        public boolean equals(Object other) {
            return text.equals(other) || other instanceof Alias alias && alias.text.equals(text);
        }
    }

    static Object key(int kinds) {
        int kind = random.nextInt(kinds);
        int id = random.nextInt(250);
        int hash = HASHES[random.nextInt(HASHES.length)];
        long bits = (long) id << 32 | ((id ^ hash) & 0xffffffffL);
        return switch (kind) {
            case 0 -> text(id, random.nextInt(8) == 0 ? 9 : 8);
            case 1 -> Long.valueOf(bits);
            case 2 -> id < 4
                    ? new double[] {0.0, -0.0, Double.NaN, Double.longBitsToDouble(0x7ff8000000000001L)}[id]
                    : Double.longBitsToDouble(bits);
            case 3 -> new UUID(bits, random.nextBoolean() ? 0 : -1L << 32 | 0xffffffffL);
            case 4 -> Integer.valueOf(id << 16 | id);
            case 5 -> new Plain(id, hash);
            default -> new Alias(text(id, 8));
        };
    }

    static final class Pair {
        final Object key;
        Integer value;

        Pair(Object key, Integer value) {
            this.key = key;
            this.value = value;
        }
    }

    static final class Run {
        final ConcurrentHashMap<Object, Integer> map = new ConcurrentHashMap<>();
        /** In insertion order. A lookup asks the newest first. */
        final List<Pair> pairs = new ArrayList<>();
        /** The keys whose functions are running. */
        final List<Object> computing = new ArrayList<>();
        final int kinds;

        Run(int kinds) {
            this.kinds = kinds;
        }

        static boolean same(Object asked, Object held) {
            return asked.hashCode() == held.hashCode() && (asked == held || asked.equals(held));
        }

        Pair find(Object key) {
            for (int i = pairs.size() - 1; i >= 0; i--) {
                if (same(key, pairs.get(i).key)) {
                    return pairs.get(i);
                }
            }
            return null;
        }

        boolean recursive(Object key) {
            for (Object running : computing) {
                if (same(key, running)) {
                    return true;
                }
            }
            return false;
        }

        void store(Pair pair, Object key, Integer value) {
            if (value == null) {
                pairs.remove(pair);
            } else if (pair != null) {
                pair.value = value;
            } else {
                pairs.add(new Pair(key, value));
            }
        }

        static final class Failure extends RuntimeException {
        }

        // What a function does before it answers.
        Integer answer() {
            if (computing.size() < 3 && random.nextInt(6) == 0) {
                for (int n = random.nextInt(random.nextInt(20) == 0 ? 120 : 4); n >= 0; n--) {
                    step();
                }
            }
            if (random.nextInt(30) == 0) {
                throw new Failure();
            }
            return random.nextInt(4) == 0 ? null : random.nextInt(1000);
        }

        Integer running(Object key) {
            computing.add(key);
            try {
                return answer();
            } finally {
                computing.remove(computing.size() - 1);
            }
        }

        void step() {
            operations++;
            Object key = key(kinds);
            // Removals gain and lose ground in turns, so bins grow past the index and shrink again.
            int operation = operations / 3000 % 2 == 1 && random.nextBoolean() ? 6 : random.nextInt(14);
            boolean reads = operation == 4 || operation == 5;
            if (!reads && operation != 13 && recursive(key)) {
                try {
                    write(key, operation);
                    throw new AssertionError("no recursive update: " + operation + " " + key);
                } catch (IllegalStateException e) {
                    expect(e.getMessage(), "Recursive update", "message");
                }
                return;
            }
            try {
                write(key, operation);
            } catch (Failure e) {
                // The function threw, so its call changed nothing of its own.
            }
        }

        void write(Object key, int operation) {
            Pair at = find(key);
            Integer old = at == null ? null : at.value;
            Integer next = random.nextInt(1000);
            boolean refused = recursive(key);
            switch (operation) {
                case 0, 1, 2 -> {
                    expect(map.put(key, next), old, "put");
                    store(find(key), key, next);
                }
                case 3 -> {
                    expect(map.putIfAbsent(key, next), old, "putIfAbsent");
                    if (at == null) {
                        store(null, key, next);
                    }
                }
                case 4 -> expect(map.get(key), old, "get");
                case 5 -> expect(map.containsKey(key), at != null, "containsKey");
                case 6, 7 -> {
                    expect(map.remove(key), old, "remove");
                    if (at != null) {
                        pairs.remove(at);
                    }
                }
                case 8 -> {
                    Integer wanted = random.nextBoolean() && old != null ? old : next;
                    boolean held = at != null && old.equals(wanted);
                    expect(map.remove(key, wanted), held, "remove pair");
                    if (held) {
                        pairs.remove(at);
                    }
                }
                case 9 -> {
                    Integer[] result = new Integer[1];
                    Integer returned = map.compute(key, (k, v) -> {
                        expect(v, old, "compute old");
                        return result[0] = running(key);
                    });
                    expect(returned, result[0], "compute");
                    // The function may have added an alias of the key, which leaves this node as it was.
                    store(at, key, result[0]);
                }
                case 10 -> {
                    Integer[] result = new Integer[1];
                    Integer returned = map.computeIfAbsent(key, k -> result[0] = running(key));
                    expect(returned, at != null ? old : result[0], "computeIfAbsent");
                    if (at == null && result[0] != null) {
                        store(null, key, result[0]);
                    }
                }
                case 11 -> {
                    Integer[] result = new Integer[1];
                    Integer returned = map.computeIfPresent(key, (k, v) -> result[0] = running(key));
                    expect(returned, result[0], "computeIfPresent");
                    if (at != null) {
                        store(at, key, result[0]);
                    }
                }
                case 12 -> {
                    Integer[] result = new Integer[1];
                    Integer returned = map.merge(key, next, (a, b) -> result[0] = running(key));
                    expect(returned, at == null ? next : result[0], "merge");
                    store(at, key, at == null ? next : result[0]);
                }
                default -> {
                    if (refused || random.nextInt(40) != 0) {
                        Iterator<Object> keys = map.keySet().iterator();
                        for (int n = random.nextInt(pairs.size() + 1); n > 0 && keys.hasNext(); n--) {
                            keys.next();
                        }
                        if (keys.hasNext()) {
                            Object held = keys.next();
                            Pair removed = find(held);
                            if (!recursive(held)) {
                                keys.remove();
                                pairs.remove(removed);
                            }
                        }
                    } else if (computing.stream().noneMatch(k -> find(k) != null)) {
                        map.clear();
                        pairs.clear();
                    }
                }
            }
        }

        void check() {
            expect(map.size(), pairs.size(), "size");
            Iterator<Map.Entry<Object, Integer>> entries = map.entrySet().iterator();
            Map<Object, Integer> held = new HashMap<>();
            for (Pair pair : pairs) {
                Map.Entry<Object, Integer> entry = entries.next();
                expect(entry.getKey() == pair.key, true, "order at " + pair.key);
                expect(entry.getValue(), pair.value, "value of " + pair.key);
            }
            expect(entries.hasNext(), false, "no more entries");
            Map<Integer, Integer> perHash = new HashMap<>();
            for (Pair pair : pairs) {
                expect(map.get(pair.key), find(pair.key).value, "get " + pair.key);
                longest = Math.max(longest, perHash.merge(pair.key.hashCode(), 1, Integer::sum));
            }
        }
    }

    static void expect(Object actual, Object expected, String what) {
        if (!Objects.equals(actual, expected)) {
            throw new AssertionError("after " + operations + " operations, " + what + ": " + actual + ", want " + expected);
        }
    }

    public static void main(String[] args) {
        for (int seed = 0; seed < 24; seed++) {
            random = new Random(seed);
            // Sorted keys alone, all kinds, and mostly keys of the program's classes.
            Run run = new Run(seed % 3 == 0 ? 4 : 7);
            int end = operations + 6000;
            while (operations < end) {
                run.step();
                if (random.nextInt(200) == 0) {
                    run.check();
                }
            }
            run.check();
        }
        System.out.println("matches the list, one hash code held over 80 keys: " + (longest > 80));
    }
}
